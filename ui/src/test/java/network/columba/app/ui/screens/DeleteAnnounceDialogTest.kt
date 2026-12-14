package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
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
 * Layer B (interaction contract) for [DeleteAnnounceDialog], mounted alone instead of through
 * the announce screen's peer context menu (issue 158, `plan-harness.md` §1).
 *
 * Dropping an announce is a list edit, not a contact deletion, and that distinction lives in
 * this dialog alone: the body names the peer *and* promises they come back on the next
 * announce, so the pin below holds both halves of the sentence together. The action contract
 * is the usual three-exclusion set: "Delete" runs `onConfirm` exactly once and never the
 * dismiss branch, "Cancel" dismisses and removes nothing, and `onDismissRequest` — the
 * system-back exit, independent of Cancel — removes nothing either.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DeleteAnnounceDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var dropCount = 0
    private var keepCount = 0

    @Test
    fun deleteAction_dropsTheAnnounceOnceAndNeverKeepsIt() {
        mount("Dana's Relay")

        composeRule.onNodeWithText(resText(R.string.delete)).performClick()
        composeRule.waitForIdle()

        assertEquals(1, dropCount)
        assertEquals(0, keepCount)
    }

    @Test
    fun cancelButton_keepsTheAnnounceAndDropsNothing() {
        mount("Dana's Relay")

        composeRule.onNodeWithText(resText(R.string.cancel)).performClick()
        composeRule.waitForIdle()

        assertEquals(1, keepCount)
        assertEquals(0, dropCount)
    }

    @Test
    fun systemBackPress_keepsTheAnnounceAndDropsNothing() {
        // Back is a third exit: the caller must learn the user left, or the dialog state stays
        // open behind them. Delivered to the dialog window because injected key events stop at
        // the host view under Robolectric.
        mount("Dana's Relay")
        val dialogWindow =
            requireNotNull(ShadowDialog.getLatestDialog()) {
                "the dialog must own a platform window"
            }

        dialogWindow.onBackPressed()
        composeRule.waitForIdle()

        assertEquals(1, keepCount)
        assertEquals(0, dropCount)
    }

    @Test
    fun bodyNamesThePeerAndTheirReappearanceSoTheActionReadsAsAListEdit() {
        mount("Dana's Relay")

        composeRule.onNodeWithText(resText(R.string.announce_delete_title)).assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.announce_delete_body, "Dana's Relay"))
            .assertIsDisplayed()
    }

    private fun mount(peerName: String) {
        composeRule.setContent {
            MaterialTheme {
                DeleteAnnounceDialog(
                    peerName = peerName,
                    onConfirm = { dropCount++ },
                    onDismiss = { keepCount++ },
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
