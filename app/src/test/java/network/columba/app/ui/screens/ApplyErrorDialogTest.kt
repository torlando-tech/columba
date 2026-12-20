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
 * Layer B (interaction contract) for [ApplyErrorDialog], mounted alone (issue 158,
 * `plan-harness.md` §1).
 *
 * The dialog's job is to make a backend failure legible, so the state-in/UI-out half is the
 * raw `errorMessage`: it reaches the tree verbatim, sitting between the generic explanation and
 * the notice that the edits were kept, and it stays dismissable even when the backend reports an
 * empty reason (an undismissable error dialog would trap the user on a dead screen). There is a
 * single callback, reachable two ways — the OK button and `onDismissRequest` (system back),
 * which is not the same code path and so is pinned separately.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ApplyErrorDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var dismissedRuns = 0

    @Test
    fun failedApply_showsTheRawReasonBetweenTheExplanationAndTheSavedNotice() {
        mount(Failure.REASON)

        composeRule.onNodeWithText(Failure.REASON).assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.iface_mgmt_apply_failed_detail))
            .assertIsDisplayed()
        // Clipped by the short compose test window, so tree presence rather than visibility.
        composeRule
            .onNodeWithText(resText(R.string.iface_mgmt_apply_failed_saved))
            .assertExists()
    }

    @Test
    fun okButton_dismissesTheFailureOnce() {
        mount(Failure.REASON)

        composeRule.onNodeWithText(resText(R.string.iface_ok)).performClick()
        composeRule.waitForIdle()

        assertEquals(1, dismissedRuns)
    }

    @Test
    fun systemBackPress_dismissesTheFailure() {
        mount(Failure.REASON)
        val dialogWindow =
            requireNotNull(ShadowDialog.getLatestDialog()) {
                "the dialog must own a platform window"
            }

        dialogWindow.onBackPressed()
        composeRule.waitForIdle()

        assertEquals(1, dismissedRuns)
    }

    @Test
    fun blankReason_stillLeavesTheUserAnOkButton() {
        // A failure with no message must not become an undismissable dialog.
        mount("")

        composeRule.onNodeWithText(resText(R.string.iface_mgmt_apply_failed_title)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.iface_ok)).performClick()
        composeRule.waitForIdle()

        assertEquals(1, dismissedRuns)
    }

    private fun mount(errorMessage: String) {
        composeRule.setContent {
            MaterialTheme {
                ApplyErrorDialog(
                    errorMessage = errorMessage,
                    onDismiss = { dismissedRuns++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    private companion object Failure {
        const val REASON = "RNode /dev/ttyUSB0: [Errno 13] Permission denied"
    }
}
