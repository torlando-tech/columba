package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * Layer B (interaction contract) of the extraction-equivalence harness for
 * [SelectableTextDialog] — `plan-harness.md` §1, issue 168.
 *
 * Two exits, one callback: the Done button and `onDismissRequest` (system back)
 * must both reach the caller's `onDismiss`, and nothing else may. The third
 * claim is the reason the dialog wraps its body in [SelectableMessageText] with
 * a height cap: a long message must scroll inside the dialog instead of growing
 * it past the window and taking the only exit with it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SelectableTextDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var dismissCount = 0

    @Test
    fun rendersTitleMessageBodyAndTheSingleExit() {
        showDialog(SHORT_BODY)

        composeRule.onNodeWithText("Select text").assertIsDisplayed()
        composeRule.onNodeWithText(SHORT_BODY, substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("Done").assertIsDisplayed()
        assertEquals("rendering the dialog must not dismiss it", 0, dismissCount)
    }

    @Test
    fun doneButton_firesDismissExactlyOnce() {
        showDialog(SHORT_BODY)

        composeRule.onNodeWithText("Done").performClick()
        composeRule.waitForIdle()

        assertEquals("Done must run the caller's dismissal exactly once", 1, dismissCount)
    }

    @Test
    fun backPressDismissal_firesTheSameDismiss() {
        // `onDismissRequest` is an exit independent of the Done button. Compose
        // handles back on the dialog window's own callback — injected key events
        // stop at the host view under Robolectric — so the press goes there.
        showDialog(SHORT_BODY)
        val dialogWindow =
            requireNotNull(ShadowDialog.getLatestDialog()) {
                "the dialog must own a platform window"
            }

        dialogWindow.onBackPressed()
        composeRule.waitForIdle()

        assertEquals("back must run the same dismissal as Done", 1, dismissCount)
    }

    @Test
    fun longMessage_scrollsInsideTheDialog_soTheExitStaysOnScreen() {
        val body = "Relay standing by.\n".repeat(40)
        showDialog(body)

        val range =
            composeRule
                .onNodeWithText(body, substring = false)
                .fetchSemanticsNode("dialog body")
                .config[SemanticsProperties.ScrollAxisRange]

        assertTrue(
            "a long message must scroll inside the dialog, got maxValue=${range.maxValue}",
            range.maxValue > 0f,
        )
        composeRule.onNodeWithText("Done").assertIsDisplayed()
    }

    private fun showDialog(text: String) {
        composeRule.setContent {
            SelectableTextDialog(
                text = text,
                onDismiss = { dismissCount++ },
            )
        }
    }

    companion object {
        private const val SHORT_BODY = "Standing by at the relay node."
    }
}
