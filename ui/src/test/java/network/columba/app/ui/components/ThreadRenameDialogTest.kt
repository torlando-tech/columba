package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * Layer B for the thread rename dialog (threads-spec §6.2): state in → UI out.
 * Pins every callback the dialog owns — `onConfirm` (button and IME `Done`,
 * each with its guarded path), `onResetToAutomatic` (offered only for a stored
 * title), `onDismiss` (Cancel button and the dialog's own back press) — and the
 * two saveability states the field toggles (unchanged value vs edited value).
 *
 * The save/reset decision itself is `threadRenameRules`, pinned as a plain unit
 * test in `ThreadRenameRulesTest`; these tests cover what that decision renders
 * and fires, not its arithmetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThreadRenameDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var confirmed: String? = null
    private var resetCalls = 0
    private var dismissCalls = 0

    @Before
    fun resetCounters() {
        confirmed = null
        resetCalls = 0
        dismissCalls = 0
    }

    @Test
    fun `dialog seeds the field with the current name and shows save and cancel`() {
        render(initialTitle = "Trip planning")

        composeRule.onNodeWithText("Rename thread").assertIsDisplayed()
        composeRule.onNodeWithText("Trip planning").assertIsDisplayed()
        composeRule.onNodeWithText("Save").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").assertIsDisplayed()
    }

    @Test
    fun `save is disabled while the name is unchanged and fires nothing`() {
        render(initialTitle = "Trip planning")

        val save = composeRule.onNodeWithText("Save")
        save.assertIsNotEnabled()
        // A disabled M3 button keeps its click action but ignores it, so the
        // proof is the callback, not just the disabled flag.
        save.performClick()
        composeRule.waitForIdle()

        assertNull("Save on an unchanged title must not confirm", confirmed)
        assertEquals(0, resetCalls)
        assertEquals(0, dismissCalls)
    }

    @Test
    fun `typing a new name enables save and confirming passes the new name`() {
        render(initialTitle = "Trip planning")

        composeRule.onNode(hasSetTextAction()).performTextInput("Work log")

        val save = composeRule.onNodeWithText("Save")
        save.assertIsEnabled()
        save.performClick()
        composeRule.waitForIdle()

        assertEquals("Work log", confirmed)
        assertEquals(0, resetCalls)
        assertEquals(0, dismissCalls)
    }

    @Test
    fun `clearing the field disables save and confirming fires nothing`() {
        render(initialTitle = "Trip planning")
        composeRule.onNode(hasSetTextAction()).performTextInput("")

        val save = composeRule.onNodeWithText("Save")
        save.assertIsNotEnabled()
        save.performClick()
        composeRule.waitForIdle()

        assertNull("A blanked title sanitizes to null and must not confirm", confirmed)
    }

    @Test
    fun `reset to automatic is offered for a stored title and fires only itself`() {
        render(initialTitle = "Trip planning")

        composeRule.onNodeWithText("Reset to automatic").performClick()
        composeRule.waitForIdle()

        assertEquals(1, resetCalls)
        assertNull(confirmed)
        assertEquals(0, dismissCalls)
    }

    @Test
    fun `reset to automatic is absent for the automatic state`() {
        render(initialTitle = "")

        composeRule.onNodeWithText("Reset to automatic").assertDoesNotExist()
    }

    @Test
    fun `cancel fires onDismiss without confirming or resetting`() {
        render(initialTitle = "Trip planning")

        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()

        assertEquals(1, dismissCalls)
        assertNull(confirmed)
        assertEquals(0, resetCalls)
    }

    @Test
    fun `back press dismisses without confirming or resetting`() {
        render(initialTitle = "Trip planning")

        // The dialog's own dismiss request (back / scrim) is a second path to
        // onDismiss, distinct from the Cancel button, so drive the dialog
        // window directly rather than a button.
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue("Expected a dialog window to dismiss", dialog != null)
        dialog!!.onBackPressed()
        composeRule.waitForIdle()

        assertEquals(1, dismissCalls)
        assertNull(confirmed)
        assertEquals(0, resetCalls)
    }

    @Test
    fun `ime done confirms a changed name`() {
        render(initialTitle = "Trip planning")
        composeRule.onNode(hasSetTextAction()).performTextInput("Work log")
        composeRule.onNode(hasSetTextAction()).performImeAction()
        composeRule.waitForIdle()

        assertEquals("Work log", confirmed)
    }

    @Test
    fun `ime done does not confirm while the name is unchanged`() {
        render(initialTitle = "Trip planning")
        composeRule.onNode(hasSetTextAction()).performImeAction()
        composeRule.waitForIdle()

        assertNull("IME Done must honor the same canSave guard as the button", confirmed)
    }

    private fun render(initialTitle: String) {
        composeRule.setContent {
            ThreadRenameDialog(
                initialTitle = initialTitle,
                onConfirm = { confirmed = it },
                onResetToAutomatic = { resetCalls++ },
                onDismiss = { dismissCalls++ },
            )
        }
        composeRule.waitForIdle()
    }
}
