package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * Layer B (interaction contract) of the extraction-equivalence harness for
 * [AddContactConfirmationDialog] — `plan-harness.md` §3.
 *
 * State in → UI out, plus every callback the dialog owns:
 * `onConfirm` with the trimmed nickname (and `null` when blank, the guard that
 * keeps an all-whitespace nickname out of the contacts database), `onDismiss`
 * from the Cancel button *and* from `onDismissRequest` (system back, a separate
 * exit the caller must not be able to lose), and the internal collapsed/expanded
 * hash toggle — which must never reach either callback.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AddContactConfirmationDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private var dismissCount = 0
    private val confirmations = mutableListOf<String?>()

    @Test
    fun defaultState_rendersHashSummaryNicknameFieldAndBothActions() {
        showDialog()

        composeTestRule.onNodeWithText("Add Contact?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Destination Hash").assertIsDisplayed()
        composeTestRule.onNodeWithText(collapsedHash()).assertIsDisplayed()
        composeTestRule.onNodeWithText("Nickname (optional)").assertIsDisplayed()
        // Present in the tree; the compose test window is short enough that this line
        // sits at the clip edge of the dialog (finding: harness
        // add-contact-confirmation-dialog), so reachability is not asserted here.
        composeTestRule.onNodeWithText("You can add a nickname to easily identify this contact.").assertExists()
        composeTestRule.onNode(hasClickAction() and hasText("Add Contact")).assertIsDisplayed()
        composeTestRule.onNodeWithText("Cancel").assertIsDisplayed()
    }

    @Test
    fun confirmWithNickname_firesOnConfirmWithTrimmedNickname() {
        showDialog()
        composeTestRule.onNode(hasSetTextAction()).performTextInput("  Night Relay  ")

        confirm()

        assertEquals(listOf("Night Relay"), confirmations)
        assertEquals(0, dismissCount)
    }

    @Test
    fun confirmWithWhitespaceOnlyNickname_firesOnConfirmWithNull() {
        // The guarded path: a nickname of nothing but spaces must not be stored,
        // so the dialog hands the caller null instead of the raw text.
        showDialog()
        composeTestRule.onNode(hasSetTextAction()).performTextInput("   ")

        confirm()

        assertEquals(listOf<String?>(null), confirmations)
    }

    @Test
    fun confirmWithoutTouchingNickname_firesOnConfirmWithNull() {
        showDialog()

        confirm()

        assertEquals(listOf<String?>(null), confirmations)
    }

    @Test
    fun cancel_firesOnDismissWithoutConfirming() {
        showDialog()

        composeTestRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()

        assertEquals(1, dismissCount)
        assertEquals(emptyList<String?>(), confirmations)
    }

    @Test
    fun backPressDismissal_firesOnDismissWithoutConfirming() {
        // `AlertDialog.onDismissRequest` is an exit independent of the Cancel
        // button, so it gets its own pin: leaving with the system back gesture
        // must run the same "walked away" dismissal and must never add a
        // contact. Compose handles back through the dialog window's own
        // callback — injected key events stop at the host view under
        // Robolectric — so the press is delivered to that window.
        showDialog()
        val dialogWindow = requireNotNull(
            ShadowDialog.getLatestDialog(),
        ) { "the dialog must own a platform window" }

        dialogWindow.onBackPressed()
        composeRule.waitForIdle()

        assertEquals(1, dismissCount)
        assertEquals(emptyList<String?>(), confirmations)
    }

    @Test
    fun showFullToggle_revealsFullHashThenCollapsesAgainWithoutCallingBack() {
        showDialog()

        composeTestRule.onNodeWithText("Show full").performClick()
        composeRule.waitForIdle()
        composeTestRule.onNodeWithText(DESTINATION_HASH).assertIsDisplayed()
        composeTestRule.onNodeWithText(collapsedHash()).assertDoesNotExist()

        composeTestRule.onNodeWithText("Show less").performClick()
        composeRule.waitForIdle()
        composeTestRule.onNodeWithText(collapsedHash()).assertIsDisplayed()

        assertEquals(0, dismissCount)
        assertEquals(emptyList<String?>(), confirmations)
    }

    private fun confirm() {
        composeTestRule.onNode(hasClickAction() and hasText("Add Contact")).performClick()
        composeRule.waitForIdle()
    }

    private fun collapsedHash() = "${DESTINATION_HASH.take(8)}...${DESTINATION_HASH.takeLast(8)}"

    private fun showDialog() {
        composeRule.setContent {
            MaterialTheme {
                AddContactConfirmationDialog(
                    destinationHash = DESTINATION_HASH,
                    onDismiss = { dismissCount++ },
                    onConfirm = { nickname -> confirmations += nickname },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private companion object {
        const val DESTINATION_HASH = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
    }
}
