package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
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
 * Layer B (interaction contract) for [ClearAllAnnouncesDialog], mounted alone rather than from
 * the announce screen's overflow menu (issue 158, `plan-harness.md` §1).
 *
 * This is the one announce dialog that empties the whole list, so two things are pinned beyond
 * the callback wiring: the confirm control carries the scoped label "Clear All" — it must not
 * degrade to the sibling [DeleteAnnounceDialog]'s "Delete", which would hide how much it
 * removes — and the body keeps the My Contacts exemption the confirm relies on. Callbacks are
 * exclusive as usual: confirming never dismisses through Cancel, and cancelling or pressing
 * back (the independent `onDismissRequest` exit) clears nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ClearAllAnnouncesDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var clearedRuns = 0
    private var leftAloneRuns = 0

    @Test
    fun clearAllAction_emptiesTheListOnceWithoutDismissal() {
        mount()

        composeRule
            .onNode(hasClickAction() and hasText(resText(R.string.announce_clear_all_confirm)))
            .performClick()
        composeRule.waitForIdle()

        assertEquals(1, clearedRuns)
        assertEquals(0, leftAloneRuns)
    }

    @Test
    fun cancelButton_leavesTheListAloneAndClearsNothing() {
        mount()

        composeRule.onNodeWithText(resText(R.string.cancel)).performClick()
        composeRule.waitForIdle()

        assertEquals(1, leftAloneRuns)
        assertEquals(0, clearedRuns)
    }

    @Test
    fun systemBackPress_leavesTheListAloneAndClearsNothing() {
        mount()
        val dialogWindow =
            requireNotNull(ShadowDialog.getLatestDialog()) {
                "the dialog must own a platform window"
            }

        dialogWindow.onBackPressed()
        composeRule.waitForIdle()

        assertEquals(1, leftAloneRuns)
        assertEquals(0, clearedRuns)
    }

    @Test
    fun confirmIsLabelledClearAllAndNotTheSingleAnnounceDelete() {
        mount()

        composeRule
            .onNodeWithText(resText(R.string.announce_clear_all_confirm))
            .assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.delete)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.announce_clear_all_title)).assertIsDisplayed()
        // The exemption is the only reason a user taps this; it lives in the body, which the
        // short compose test window can clip, so presence in the tree is what is asserted.
        composeRule.onNodeWithText(resText(R.string.announce_clear_all_body)).assertExists()
    }

    private fun mount() {
        composeRule.setContent {
            MaterialTheme {
                ClearAllAnnouncesDialog(
                    onConfirm = { clearedRuns++ },
                    onDismiss = { leftAloneRuns++ },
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
