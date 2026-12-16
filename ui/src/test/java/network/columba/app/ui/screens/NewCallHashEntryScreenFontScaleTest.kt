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
 * Layer C for [NewCallHashEntryScreen] at double font scale: the busiest reachable state (a
 * resolved announce, so field + submit action + a four-row card) has to keep the primary action
 * (Derive & look up) inside the window and the card's last row of real content (Start call)
 * reachable — scrolled to, inside the window, and still firing its callback, because an
 * off-window press under Robolectric is a silent no-op.
 *
 * `@GraphicsMode(NATIVE)` is required: Robolectric's legacy renderer stubs `Paint.measureText`,
 * so at legacy mode a font-scale change would report an invariant layout and this gate could
 * never go red.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class NewCallHashEntryScreenFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val harness = NewCallHashEntryScreenHarness(composeRule)

    @Test
    fun doubleFontScaleKeepsSubmitActionWithinWindow() {
        harness.renderResolved(windowHeightDp = 360)
        assertWithinWindow(composeRule.onNodeWithText(resText(R.string.new_call_derive_and_lookup)))
    }

    @Test
    fun doubleFontScaleKeepsCardActionReachableByScrolling() {
        harness.renderResolved(windowHeightDp = 360)
        val startCall = composeRule.onNodeWithText(resText(R.string.new_call_start_call))
        composeRule.dragToTop()
        repeat(2) { composeRule.dragTowardBottom() }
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
