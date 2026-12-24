package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.ui.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w640dp-h320dp", sdk = [34], application = Application::class)
class PeerSearchScreenLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val harness = PeerSearchScreenHarness(composeRule)

    @Test
    fun shortLandscapeKeepsFieldWithinWindow() {
        harness.renderResolved(windowHeightDp = 320)
        assertWithinWindow(composeRule.onNode(hasSetTextAction()))
    }

    @Test
    fun shortLandscapeKeepsNoMatchesHelpReachableByScrolling() {
        harness.renderNoMatches(windowHeightDp = 320)
        val helpText = resText(R.string.new_message_reachability_help)
        val connectedText =
            resText(R.string.new_message_connected_interfaces, "Local (AutoInterface), Pixel (AndroidBLEInterface)")
        composeRule
            .onNode(hasScrollAction() and hasAnyDescendant(hasText(helpText)))
            .performScrollToNode(hasText(connectedText))
        val connected = composeRule.onNodeWithText(connectedText)
        connected.assertIsDisplayed()
        assertWithinWindow(connected)
    }

    @Test
    fun shortLandscapeKeepsStartConversationReachableByScrolling() {
        harness.renderResolved(windowHeightDp = 320)
        val startConversationText = resText(R.string.new_message_start_conversation)
        composeRule
            .onNode(hasScrollAction() and hasAnyDescendant(hasSetTextAction()))
            .performScrollToNode(hasText(startConversationText))
        val startConversation = composeRule.onNodeWithText(startConversationText)
        startConversation.assertIsDisplayed()
        assertWithinWindow(startConversation)
        startConversation.performClick()
        assertEquals(listOf(PEER_SEARCH_ANNOUNCE), harness.peerSelections)
    }

    @Test
    fun shortLandscapeKeepsCallAnywayReachableByScrolling() {
        harness.renderCallNotFound(windowHeightDp = 320)
        val callAnywayText = resText(R.string.new_call_call_anyway)
        composeRule
            .onNode(hasScrollAction() and hasAnyDescendant(hasSetTextAction()))
            .performScrollToNode(hasText(callAnywayText))
        val callAnyway = composeRule.onNodeWithText(callAnywayText)
        callAnyway.assertIsDisplayed()
        assertWithinWindow(callAnyway)
    }

    @After
    fun releaseMocks() {
        harness.release()
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)
}
