package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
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
 * Layer B (interaction contract) for [AddContactBottomSheet], mounted alone rather than behind
 * the contacts FAB (issue 173, `plan-harness.md` §1).
 *
 * `ContactsScreenTest` walks this sheet's two rows and checks that each one fires its own
 * callback. Unpinned was who closes the sheet: `ContactsScreen` stacks `ManualEntryDialog` on
 * top of this sheet and returns to the sheet when the dialog is cancelled, so the QR row has to
 * dismiss the sheet before handing over to the scanner while the manual-entry row must NOT — a
 * sheet that dismisses itself there leaves Cancel with nothing to go back to. The order matters
 * too: dismissing after launching the camera intent would tear the sheet down over the scanner.
 */
@RunWith(RobolectricTestRunner::class)
// A 320dp-tall default window pushes the sheet's second row below the fold, where a tap no-ops.
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class AddContactBottomSheetTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every callback the sheet can fire, in the order it fired them. */
    private val calls = mutableListOf<String>()

    @Test
    fun scanRow_dismissesTheSheetBeforeHandingOverToTheScanner() {
        mountSheet()

        composeRule.onNodeWithText(resText(R.string.contacts_scan_qr)).performClick()
        composeRule.waitForIdle()

        assertEquals(
            "the scanner takes the screen, so the sheet closes first and exactly once",
            listOf("dismiss", "scan"),
            calls,
        )
    }

    @Test
    fun manualEntryRow_opensTheDialogAndKeepsTheSheetMounted() {
        mountSheet()

        composeRule.onNodeWithText(resText(R.string.contacts_manual_entry)).performClick()
        composeRule.waitForIdle()

        assertEquals(
            "the entry dialog is stacked on this sheet and cancels back to it, so the row may not dismiss",
            listOf("manualEntry"),
            calls,
        )
    }

    @Test
    fun backingOutOfTheSheet_onlyDismissesIt() {
        mountSheet()

        val sheet =
            requireNotNull(ShadowDialog.getLatestDialog()) {
                "a ModalBottomSheet owns a dialog window; back must reach its dismiss request"
            }
        sheet.onBackPressed()
        composeRule.waitForIdle()

        assertEquals("backing out chooses neither option", listOf("dismiss"), calls)
    }

    private fun mountSheet() {
        composeRule.setContent {
            MaterialTheme {
                AddContactBottomSheet(
                    onDismiss = { calls += "dismiss" },
                    onScanQrCode = { calls += "scan" },
                    onManualEntry = { calls += "manualEntry" },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)
}
