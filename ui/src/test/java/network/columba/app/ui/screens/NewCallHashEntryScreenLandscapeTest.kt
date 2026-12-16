package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C for [NewCallHashEntryScreen] on a short landscape screen: the same busiest reachable
 * state (double font scale, resolved announce) inside a 640x320dp window, where the column of
 * content is tallest relative to what a real user sees. The primary action (Derive & look up)
 * must pass `assertWithinWindow`, and the card's last row of real content (Start call) must be
 * scrolled to, inside the window, and still fire its callback — an off-window press under
 * Robolectric is a silent no-op, so reachability without the click assertion would be hollow.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w640dp-h320dp", sdk = [34], application = Application::class)
class NewCallHashEntryScreenLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val harness = NewCallHashEntryScreenHarness(composeRule)

    @Test
    fun shortLandscapeKeepsSubmitActionWithinWindow() {
        harness.renderResolved(windowHeightDp = 320)
        assertWithinWindow(composeRule.onNodeWithText(resText(R.string.new_call_derive_and_lookup)))
    }

    @Test
    fun shortLandscapeKeepsCardActionReachableByScrolling() {
        harness.renderResolved(windowHeightDp = 320)
        val startCall = composeRule.onNodeWithText(resText(R.string.new_call_start_call))
        composeRule.dragToTop()
        repeat(3) { composeRule.dragTowardBottom() }
        startCall.assertIsDisplayed()
        assertWithinWindow(startCall)
        startCall.performClick()
        assertEquals(listOf(TELEPHONY_HASH), harness.startCalls)
    }

    @After
    fun releaseMocks() {
        harness.release()
    }
}
