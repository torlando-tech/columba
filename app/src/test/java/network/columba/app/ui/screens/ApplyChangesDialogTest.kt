package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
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
 * Layer B for [ApplyChangesDialog] (issue 158, `plan-harness.md` §1).
 *
 * This dialog has no callbacks at all, and that absence is the behavior: it covers a Reticulum
 * restart, so its `onDismissRequest` is deliberately a no-op and it declares no buttons. The
 * contract pinned here is therefore negative — nothing the user can touch ends the wait, either
 * a control (there is no clickable or toggleable node in the dialog) or the system back gesture
 * (which leaves the dialog mounted) — plus the positive half, that the wait is explained.
 *
 * The indeterminate `CircularProgressIndicator` in the icon slot never lets the frame clock
 * settle, so the composition is pumped by hand instead of with `waitForIdle` (plan §2.1 item 5).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ApplyChangesDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun waitingForRestart_explainsBothWhatIsHappeningAndThatItMayTakeAWhile() {
        mountBlockingDialog()

        composeRule.onNodeWithText(resText(R.string.iface_mgmt_applying_title)).assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.iface_mgmt_applying_restarting))
            .assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.iface_mgmt_applying_seconds)).assertIsDisplayed()
    }

    @Test
    fun waitingForRestart_exposesNoControlThatCouldEndTheWait() {
        mountBlockingDialog()

        // A button here would let the user walk away from a half-applied config, so the dialog
        // owns neither a confirm nor a cancel: an empty action set is the whole contract.
        assertEquals(
            "the blocking dialog must not gain an escape hatch",
            0,
            composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes().size,
        )
        assertEquals(0, composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
    }

    @Test
    fun systemBackPress_cannotWalkTheUserOutOfTheRestart() {
        mountBlockingDialog()
        val dialogWindow =
            requireNotNull(ShadowDialog.getLatestDialog()) {
                "the dialog must own a platform window"
            }

        dialogWindow.onBackPressed()
        pumpFrames()

        composeRule.onNodeWithText(resText(R.string.iface_mgmt_applying_title)).assertIsDisplayed()
    }

    private fun mountBlockingDialog() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MaterialTheme {
                ApplyChangesDialog()
            }
        }
        pumpFrames()
    }

    private fun pumpFrames() {
        repeat(3) { composeRule.mainClock.advanceTimeByFrame() }
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)
}
