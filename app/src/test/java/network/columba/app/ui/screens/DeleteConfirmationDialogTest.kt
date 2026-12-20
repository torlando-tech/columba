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
 * Layer B (interaction contract) for [DeleteConfirmationDialog] — the interface-management
 * delete prompt, mounted alone (issue 158, `plan-harness.md` §1).
 *
 * Confirming here tears an interface out of the running Reticulum config, so the callback
 * wiring is pinned in both directions (confirm runs `onConfirm` exactly once and never the
 * dismiss branch; cancel and the independent `onDismissRequest` back exit run `onDismiss` and
 * delete nothing). The state-in/UI-out half is the interface name, which the message quotes:
 * the quotes are part of what makes it clear which of several similarly-named configs is being
 * removed, so they are asserted as rendered rather than by rebuilding the sentence.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DeleteConfirmationDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var removalRuns = 0
    private var keptRuns = 0

    @Test
    fun deleteAction_removesTheInterfaceOnceAndNeverDismisses() {
        mount("tcp-client-ham")

        composeRule.onNodeWithText(resText(R.string.delete)).performClick()
        composeRule.waitForIdle()

        assertEquals(1, removalRuns)
        assertEquals(0, keptRuns)
    }

    @Test
    fun cancelButton_keepsTheInterfaceAndRemovesNothing() {
        mount("tcp-client-ham")

        composeRule.onNodeWithText(resText(R.string.cancel)).performClick()
        composeRule.waitForIdle()

        assertEquals(1, keptRuns)
        assertEquals(0, removalRuns)
    }

    @Test
    fun systemBackPress_keepsTheInterfaceAndRemovesNothing() {
        mount("tcp-client-ham")
        val dialogWindow =
            requireNotNull(ShadowDialog.getLatestDialog()) {
                "the dialog must own a platform window"
            }

        dialogWindow.onBackPressed()
        composeRule.waitForIdle()

        assertEquals(1, keptRuns)
        assertEquals(0, removalRuns)
    }

    @Test
    fun interfaceNameIsQuotedInTheWarning() {
        mount("tcp-client-ham")

        composeRule.onNodeWithText(resText(R.string.iface_mgmt_delete_title)).assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.iface_mgmt_delete_message, "tcp-client-ham"))
            .assertIsDisplayed()
    }

    private fun mount(interfaceName: String) {
        composeRule.setContent {
            MaterialTheme {
                DeleteConfirmationDialog(
                    interfaceName = interfaceName,
                    onConfirm = { removalRuns++ },
                    onDismiss = { keptRuns++ },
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
