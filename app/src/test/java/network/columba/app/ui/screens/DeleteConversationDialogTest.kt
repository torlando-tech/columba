package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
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
 * Layer B (interaction contract) for [DeleteConversationDialog], rendered on its own instead
 * of through `ChatsScreen` (issue 158, `plan-harness.md` §1).
 *
 * `ChatsScreenTest` already summons this dialog from the conversation overflow menu, so a
 * failure there cannot say which side broke. Mounted alone, these pins are the dialog's own
 * contract: its three exits are mutually exclusive — confirming deletes and must not also run
 * the walked-away branch, cancelling dismisses and must never delete, and `onDismissRequest`
 * (the system-back exit, separate from the Cancel button) dismisses without deleting — plus
 * the peer name reaching the warning body verbatim, since that name is the only thing telling
 * the user which conversation is about to be erased.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DeleteConversationDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var deleteCount = 0
    private var walkAwayCount = 0

    @Test
    fun deleteAction_deletesOnceAndNeverRunsTheWalkAwayBranch() {
        mount("Alice")

        composeRule.onNodeWithText(resText(R.string.delete)).performClick()
        composeRule.waitForIdle()

        assertEquals(1, deleteCount)
        assertEquals(
            "confirming is not walking away, or the caller hides a conversation it did not delete",
            0,
            walkAwayCount,
        )
    }

    @Test
    fun cancelButton_walksAwayOnceAndDeletesNothing() {
        mount("Alice")

        composeRule.onNodeWithText(resText(R.string.cancel)).performClick()
        composeRule.waitForIdle()

        assertEquals(1, walkAwayCount)
        assertEquals(0, deleteCount)
    }

    @Test
    fun systemBackPress_walksAwayWithoutDeleting() {
        // `onDismissRequest` is an exit independent of the Cancel button, so it gets its own
        // pin. Compose routes back through the dialog window's own callback — injected key
        // events stop at the host view under Robolectric — so the press is delivered there.
        mount("Alice")
        val dialogWindow =
            requireNotNull(ShadowDialog.getLatestDialog()) {
                "the dialog must own a platform window"
            }

        dialogWindow.onBackPressed()
        composeRule.waitForIdle()

        assertEquals(1, walkAwayCount)
        assertEquals(0, deleteCount)
    }

    @Test
    fun peerNameWithQuotesAndParentheses_reachesTheWarningVerbatim() {
        val peerName = """Relay "Node 7" (v2)"""

        mount(peerName)

        composeRule
            .onNodeWithText(resText(R.string.chats_delete_conversation_body, peerName))
            .assertIsDisplayed()
    }

    private fun mount(peerName: String) {
        composeRule.setContent {
            MaterialTheme {
                DeleteConversationDialog(
                    peerName = peerName,
                    onConfirm = { deleteCount++ },
                    onDismiss = { walkAwayCount++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)
}
