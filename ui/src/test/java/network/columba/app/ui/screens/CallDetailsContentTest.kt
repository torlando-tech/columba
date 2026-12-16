package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import network.columba.app.test.CallDetailsTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.BlockLookupState
import network.columba.app.viewmodel.CallDetailsState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CallDetailsContentTest {
    private val activityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(activityRule).around(composeRule)

    @Test
    fun `details show durable evidence and invoke current destination actions`() {
        var callAgain: Pair<String, Int>? = null
        var viewedPeer: String? = null
        composeRule.setContent {
            CallDetailsContent(
                state = callReadyState(),
                onBack = {},
                onCallAgain = { destination, profile -> callAgain = destination to profile },
                onViewPeer = { viewedPeer = it },
                onToggleBlocked = {},
                onDelete = {},
            )
        }

        composeRule.onNodeWithText("Alice").assertIsDisplayed()
        composeRule.onNodeWithText("Connected then ended").assertIsDisplayed()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Call again"))
        composeRule.onNodeWithText("Call again").performScrollTo().performClick()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("View peer details"))
        composeRule.onNodeWithText("View peer details").performClick()

        assertEquals("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" to 2, callAgain)
        assertEquals("cccccccccccccccccccccccccccccccc", viewedPeer)
    }

    @Test
    fun `identity call action remains available when current destination is unavailable`() {
        composeRule.setContent {
            CallDetailsContent(
                state = callReadyState().copy(record = record().copy(currentDestinationHash = null)),
                onBack = {},
                onCallAgain = { _, _ -> },
                onViewPeer = {},
                onToggleBlocked = {},
                onDelete = {},
            )
        }

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Call again"))
        composeRule.onNodeWithText("Call again").assertIsDisplayed()
        composeRule.onNodeWithText("View peer details").assertDoesNotExist()
    }

    @Test
    fun `unknown block authority disables call again`() {
        composeRule.setContent {
            CallDetailsContent(
                state = callReadyState().copy(blockState = BlockLookupState.LOADING),
                onBack = {},
                onCallAgain = { _, _ -> },
                onViewPeer = {},
                onToggleBlocked = {},
                onDelete = {},
            )
        }

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Call again"))
        composeRule.onNodeWithText("Call again").assertIsNotEnabled()
    }

    @Test
    fun `blocked identity disables call again`() {
        composeRule.setContent {
            CallDetailsContent(
                state = callReadyState().copy(blockState = BlockLookupState.BLOCKED, canStartCall = false),
                onBack = {},
                onCallAgain = { _, _ -> },
                onViewPeer = {},
                onToggleBlocked = {},
                onDelete = {},
            )
        }

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Call again"))
        composeRule.onNodeWithText("Call again").assertIsNotEnabled()
    }

    @Test
    fun `missing identity-scoped record fails closed`() {
        composeRule.setContent {
            CallDetailsContent(
                state = CallDetailsState(record = null, isLoading = false),
                onBack = {},
                onCallAgain = { _, _ -> },
                onViewPeer = {},
                onToggleBlocked = {},
                onDelete = {},
            )
        }

        composeRule.onNodeWithText("Call record not found").assertIsDisplayed()
    }

    @Test
    fun `projection error fails closed without stale actions`() {
        composeRule.setContent {
            CallDetailsContent(
                state = CallDetailsState(record = record(), isLoading = false, hasError = true),
                onBack = {},
                onCallAgain = { _, _ -> },
                onViewPeer = {},
                onToggleBlocked = {},
                onDelete = {},
            )
        }

        composeRule.onNodeWithText("Couldn’t load call details").assertIsDisplayed()
        composeRule.onNodeWithText("Call again").assertDoesNotExist()
    }

    @Test
    fun `top bar back arrow is the screen's only exit`() {
        var backed = false
        composeRule.setContent {
            CallDetailsContent(
                state = callReadyState(),
                onBack = { backed = true },
                onCallAgain = { _, _ -> },
                onViewPeer = {},
                onToggleBlocked = {},
                onDelete = {},
            )
        }

        composeRule.onNodeWithContentDescription("Navigate up").performClick()

        assertTrue("the bar's navigation icon must route to onBack", backed)
    }

    @Test
    fun `delete action in the bar routes to the delete callback`() {
        var deleted = false
        composeRule.setContent {
            CallDetailsContent(
                state = callReadyState(),
                onBack = {},
                onCallAgain = { _, _ -> },
                onViewPeer = {},
                onToggleBlocked = {},
                onDelete = { deleted = true },
            )
        }

        composeRule.onNodeWithContentDescription("Delete call record").performClick()

        assertTrue("the delete action must open the screen's own confirmation", deleted)
    }

    @Test
    fun `delete action is withheld while the attempt is unfinished`() {
        composeRule.setContent {
            CallDetailsContent(
                state = callReadyState().copy(record = record(endedAt = null)),
                onBack = {},
                onCallAgain = { _, _ -> },
                onViewPeer = {},
                onToggleBlocked = {},
                onDelete = {},
            )
        }

        composeRule.onNodeWithContentDescription("Navigate up").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Delete call record").assertDoesNotExist()
    }

    @Test
    fun `block action routes to the toggle callback for a matched identity`() {
        var toggled = false
        composeRule.setContent {
            CallDetailsContent(
                state = callReadyState(),
                onBack = {},
                onCallAgain = { _, _ -> },
                onViewPeer = {},
                onToggleBlocked = { toggled = true },
                onDelete = {},
            )
        }

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Block peer"))
        composeRule.onNodeWithText("Block peer").performClick()

        assertTrue("an unblocked, identity-matched peer must be blockable", toggled)
    }

    @Test
    fun `block action is disabled when the local identity no longer matches`() {
        composeRule.setContent {
            CallDetailsContent(
                state = callReadyState().copy(localIdentityMatches = false),
                onBack = {},
                onCallAgain = { _, _ -> },
                onViewPeer = {},
                onToggleBlocked = {},
                onDelete = {},
            )
        }

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Block peer"))
        composeRule.onNodeWithText("Block peer").assertIsNotEnabled()
    }

    @Test
    fun `block action is disabled while block authority is unknown`() {
        composeRule.setContent {
            CallDetailsContent(
                state = callReadyState().copy(blockState = BlockLookupState.LOADING),
                onBack = {},
                onCallAgain = { _, _ -> },
                onViewPeer = {},
                onToggleBlocked = {},
                onDelete = {},
            )
        }

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Block peer"))
        composeRule.onNodeWithText("Block peer").assertIsNotEnabled()
    }

    @Test
    fun `block action offers the reverse operation once blocked`() {
        composeRule.setContent {
            CallDetailsContent(
                state = callReadyState().copy(blockState = BlockLookupState.BLOCKED),
                onBack = {},
                onCallAgain = { _, _ -> },
                onViewPeer = {},
                onToggleBlocked = {},
                onDelete = {},
            )
        }

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Unblock peer"))
        composeRule.onNodeWithText("Unblock peer").assertIsEnabled()
        composeRule.onNodeWithText("Block peer").assertDoesNotExist()
    }

    private fun record(
        endedAt: Long? = 63_000L,
        currentDestinationHash: String? = CallDetailsTestFixtures.DESTINATION_HASH,
    ) = CallDetailsTestFixtures.record(
        endedAt = endedAt,
        currentDestinationHash = currentDestinationHash,
    )

    private fun callReadyState() = CallDetailsTestFixtures.state()
}
