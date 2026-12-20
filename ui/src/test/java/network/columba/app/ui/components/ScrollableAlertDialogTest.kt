package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * Layer B (interaction contract) of the extraction-equivalence harness for
 * [ScrollableAlertDialog] — `plan-harness.md` §3.
 *
 * The helper's own contract, independent of any caller's buttons: the icon,
 * title and text slots render, both caller-provided buttons fire their clicks
 * when tapped, a long text body is wrapped in a scroll container (the whole
 * point of the helper — content taller than the 400dp cap must still be
 * reachable), and `onDismissRequest` fires from the system back gesture.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ScrollableAlertDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private var confirmCount = 0
    private var dismissButtonCount = 0
    private var dismissRequestCount = 0

    @Test
    fun rendersIconTitleTextConfirmAndDismissButtons() {
        showDialog(
            icon = { Text("InfoIcon") },
        )

        composeTestRule.onNodeWithText("InfoIcon").assertIsDisplayed()
        composeTestRule.onNodeWithText("Title").assertIsDisplayed()
        composeTestRule.onNodeWithText("Body text").assertIsDisplayed()
        composeTestRule.onNode(hasClickAction() and hasText("Confirm")).assertIsDisplayed()
        composeTestRule.onNode(hasClickAction() and hasText("Dismiss")).assertIsDisplayed()
    }

    @Test
    fun confirmButton_firesCallerCallbackWithoutDismissing() {
        showDialog()

        composeTestRule.onNode(hasClickAction() and hasText("Confirm")).performClick()
        composeRule.waitForIdle()

        assertEquals(1, confirmCount)
        assertEquals(0, dismissButtonCount)
        assertEquals(0, dismissRequestCount)
    }

    @Test
    fun dismissButton_firesCallerCallbackWithoutConfirming() {
        showDialog(dismissButton = true)

        composeTestRule.onNode(hasClickAction() and hasText("Dismiss")).performClick()
        composeRule.waitForIdle()

        assertEquals(0, confirmCount)
        assertEquals(1, dismissButtonCount)
        assertEquals(0, dismissRequestCount)
    }

    @Test
    fun backPressDismissal_firesOnDismissRequestWithoutConfirmOrDismiss() {
        // `onDismissRequest` is an exit independent of the caller's buttons —
        // the system back gesture must still run it. Compose delivers back
        // through the dialog window's own callback — injected key events stop
        // at the host view under Robolectric — so the press goes to that window.
        showDialog()
        val dialogWindow =
            requireNotNull(ShadowDialog.getLatestDialog()) {
                "the dialog must own a platform window"
            }

        dialogWindow.onBackPressed()
        composeRule.waitForIdle()

        assertEquals(0, confirmCount)
        assertEquals(0, dismissButtonCount)
        assertEquals(1, dismissRequestCount)
    }

    @Test
    fun longTextBody_isWrappedInAScrollableContainer() {
        // The helper's existence reason: a text taller than the 400dp cap
        // scrolls instead of being clipped. Pin the scroll wrapper itself
        // (the expandable content), not the scroll physics.
        showDialog(
            text = {
                Text(
                    "Line \n".repeat(200),
                )
            },
        )

        composeTestRule.onNode(hasScrollAction()).assertIsDisplayed()
    }

    private fun showDialog(
        icon: @androidx.compose.runtime.Composable () -> Unit = { Text("Icon") },
        title: @androidx.compose.runtime.Composable () -> Unit = { Text("Title") },
        text: @androidx.compose.runtime.Composable () -> Unit = { Text("Body text") },
        dismissButton: Boolean = true,
    ) {
        composeRule.setContent {
            MaterialTheme {
                ScrollableAlertDialog(
                    onDismissRequest = { dismissRequestCount++ },
                    icon = icon,
                    title = { title() },
                    text = { text() },
                    confirmButton = {
                        TextButton(onClick = { confirmCount++ }) {
                            Text("Confirm")
                        }
                    },
                    dismissButton =
                        if (dismissButton) {
                            {
                                TextButton(onClick = { dismissButtonCount++ }) {
                                    Text("Dismiss")
                                }
                            }
                        } else {
                            null
                        },
                )
            }
        }
        composeRule.waitForIdle()
    }
}
