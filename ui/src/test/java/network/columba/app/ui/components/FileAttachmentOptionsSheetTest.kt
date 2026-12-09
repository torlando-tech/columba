package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertFalse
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
 * Layer B of the UI extraction harness for [FileAttachmentOptionsSheet]: every callback
 * the sheet can fire, with the state that decides whether it exists at all.
 *
 * `AttachmentTextGoldenTest` already pins which strings this sheet renders (all
 * callbacks no-ops), so nothing here re-asserts the labels: what is pinned instead is
 * that the filename header, each option row and the dismiss affordance reach the right
 * callback and *only* the right callback - the three `clickable` modifiers plus
 * `onDismissRequest` are the whole component, and a refactor that moves a row or swaps
 * two handlers keeps every text golden green.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FileAttachmentOptionsSheetTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private var openWithInvoked = false
    private var saveInvoked = false
    private var updatePyxisInvoked = false
    private var dismissInvoked = false

    @Before
    fun setUp() {
        openWithInvoked = false
        saveInvoked = false
        updatePyxisInvoked = false
        dismissInvoked = false
    }

    @Test
    fun plainSheet_showsFilenameAndBothOptions() {
        showSheet()

        composeTestRule.onNodeWithText(FILENAME).assertIsDisplayed()
        composeTestRule.onNodeWithText("Open with...").assertIsDisplayed()
        composeTestRule.onNodeWithText("Save to device").assertIsDisplayed()
    }

    @Test
    fun tapOpenWith_firesOnOpenWithOnly() {
        showSheet()

        composeTestRule.onNodeWithText("Open with...").performClick()

        assertTrue("tapping the row must ask to open the file", openWithInvoked)
        assertFalse("the row must not also save", saveInvoked)
        assertFalse("the row must not dismiss the sheet", dismissInvoked)
    }

    @Test
    fun tapSaveToDevice_firesOnSaveToDeviceOnly() {
        showSheet()

        composeTestRule.onNodeWithText("Save to device").performClick()

        assertTrue("tapping the row must ask to save the file", saveInvoked)
        assertFalse("the row must not also open", openWithInvoked)
        assertFalse("the row must not dismiss the sheet", dismissInvoked)
    }

    @Test
    fun withoutUpdatePyxisCallback_updateRowIsAbsent() {
        // The guarded path: a received file that is not a Pyxis package must not offer a
        // firmware flash at all - the host signals that by passing no callback.
        showSheet()

        composeTestRule.onNodeWithText("Update Pyxis").assertDoesNotExist()
    }

    @Test
    fun withUpdatePyxisCallback_updateRowIsOfferedAndFiresAlone() {
        showSheet(updatePyxis = true)

        composeTestRule.onNodeWithText("Update Pyxis").performClick()

        assertTrue("the offered row must start the update", updatePyxisInvoked)
        assertFalse("the update row must not open the package instead", openWithInvoked)
        assertFalse("the update row must not save the package instead", saveInvoked)
    }

    @Test
    fun tapScrim_firesOnDismiss() {
        showSheet()

        // Material3 publishes the modal sheet's scrim as a "Close sheet" node. The scrim
        // spans the whole screen, so a pointer tap at its centre lands on the sheet that
        // covers it - the dismiss is dispatched through the node's own click action, which
        // is also what an accessibility service performs.
        composeTestRule
            .onNodeWithContentDescription("Close sheet")
            .performSemanticsAction(SemanticsActions.OnClick)
        settleSheetDismissal()

        assertTrue("tapping the scrim must ask the host to dismiss the sheet", dismissInvoked)
        assertFalse("dismissing must not open the file on the way out", openWithInvoked)
        assertFalse("dismissing must not save the file on the way out", saveInvoked)
    }

    @Test
    fun backPress_firesOnDismiss() {
        showSheet()

        // The other dismiss path: the sheet lives in a dialog window, so system back goes
        // to that window and must land on onDismiss rather than escaping the screen.
        ShadowDialog.getLatestDialog().onBackPressed()
        settleSheetDismissal()

        assertTrue("back must ask the host to dismiss the sheet", dismissInvoked)
        assertFalse("back must not open the file on the way out", openWithInvoked)
        assertFalse("back must not save the file on the way out", saveInvoked)
    }

    private fun showSheet(updatePyxis: Boolean = false) {
        // null = "this file is not a Pyxis package", which is how the host hides the row.
        val onUpdatePyxis: (() -> Unit)? =
            if (updatePyxis) {
                { updatePyxisInvoked = true }
            } else {
                null
            }
        composeTestRule.setContent {
            FileAttachmentOptionsSheet(
                filename = FILENAME,
                onOpenWith = { openWithInvoked = true },
                onSaveToDevice = { saveInvoked = true },
                onUpdatePyxis = onUpdatePyxis,
                onDismiss = { dismissInvoked = true },
            )
        }
    }

    /**
     * A modal sheet reports dismissal only after it has animated out, so the tap (or the
     * back press) alone does not land the callback: run the composition and the test clock
     * until that hand-back arrives.
     */
    private fun settleSheetDismissal() {
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeBy(SHEET_HIDE_MS)
        composeTestRule.waitForIdle()
    }

    private companion object {
        /** Fixture shared with `AttachmentTextGoldenTest` and the layer-A test. */
        const val FILENAME = "quarterly-report.pdf"

        /** Generous upper bound for the sheet's hide animation. */
        const val SHEET_HIDE_MS = 2_000L
    }
}
