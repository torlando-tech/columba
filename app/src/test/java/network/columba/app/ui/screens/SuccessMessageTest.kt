package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) of the extraction-equivalence harness for
 * [SuccessMessage] — `plan-harness.md` §1, issue 168.
 *
 * The banner is a self-closing notice: it shows the caller's text, then walks
 * itself out after the auto-dismiss window, once. Both halves are pinned with
 * the composition clock parked, so the window is measured rather than waited on:
 * a shortened delay strands nothing but lies, and a lengthened or removed
 * `onDismiss` leaves a dead banner stacked over the interface list forever.
 *
 * The margins are deliberately ±100ms around the three-second window: the test
 * clock advances in frames, and the effect arms on the frame that composes it,
 * so an exact-millisecond assertion would be measuring the clock, not the
 * component.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SuccessMessageTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var dismissCount = 0

    @Test
    fun rendersTheCallersMessage_andDoesNotDismissItselfOnComposition() {
        renderParked(MESSAGE)

        composeRule.onNodeWithText(MESSAGE, substring = false).assertIsDisplayed()
        assertEquals("composing the banner must not dismiss it", 0, dismissCount)
    }

    @Test
    fun staysUpForTheWholeAutoDismissWindow() {
        renderParked(MESSAGE)

        composeRule.mainClock.advanceTimeBy(AUTO_DISMISS_MS - DISMISS_MARGIN_MS)

        assertEquals(
            "the banner must still be up before its auto-dismiss window closes",
            0,
            dismissCount,
        )
        composeRule.onNodeWithText(MESSAGE, substring = false).assertIsDisplayed()
    }

    @Test
    fun dismissesItselfOnce_whenTheAutoDismissWindowCloses() {
        renderParked(MESSAGE)

        composeRule.mainClock.advanceTimeBy(AUTO_DISMISS_MS + DISMISS_MARGIN_MS)

        assertEquals("the banner must dismiss itself when its window closes", 1, dismissCount)

        composeRule.mainClock.advanceTimeBy(AUTO_DISMISS_MS)
        assertEquals("the auto-dismiss timer must not re-fire", 1, dismissCount)
    }

    private fun renderParked(message: String) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SuccessMessage(
                message = message,
                onDismiss = { dismissCount++ },
            )
        }
        // One frame: the arming frame of the auto-dismiss effect. The clock stays
        // parked so the window is advanced by the test, not by the wall clock.
        composeRule.mainClock.advanceTimeByFrame()
    }

    companion object {
        private const val MESSAGE = "Interface restarted."
        private const val AUTO_DISMISS_MS = 3_000L
        private const val DISMISS_MARGIN_MS = 100L
    }
}
