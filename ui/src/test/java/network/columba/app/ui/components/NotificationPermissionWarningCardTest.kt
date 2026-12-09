package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [NotificationPermissionWarningCard] (TOR-31): the card exists to be
 * actionable, so both branches of `permanentlyDenied` must show the body Android
 * needs explained *and* fire `onAction` from the label that leads somewhere real
 * (system dialog while it still appears, app settings once it does not).
 *
 * Robolectric's stubbed text measurement inflates the multi-sentence body past the
 * tiny test viewport, so body and button are asserted as semantics nodes and the
 * action is invoked through the node's `OnClick` action — the semantics-level
 * equivalent of a tap, and the same path a real click dispatches through.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NotificationPermissionWarningCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun grantableCard_offersGrantAndFiresOnAction() {
        var actionInvoked = false
        composeRule.setContent {
            NotificationPermissionWarningCard(
                permanentlyDenied = false,
                onAction = { actionInvoked = true },
            )
        }

        composeRule.onNodeWithText("Notifications are blocked").assertIsDisplayed()
        composeRule
            .onNodeWithText("Grant the notification permission to receive them.", substring = true)
            .assertExists()
        composeRule.onNodeWithText("Open app settings").assertDoesNotExist()

        composeRule.onNodeWithText("Grant permission").performSemanticsAction(SemanticsActions.OnClick)

        assertTrue("'Grant permission' must route to onAction while the system dialog can still appear", actionInvoked)
    }

    @Test
    fun permanentlyDeniedCard_offersAppSettingsAndFiresOnAction() {
        var actionInvoked = false
        composeRule.setContent {
            NotificationPermissionWarningCard(
                permanentlyDenied = true,
                onAction = { actionInvoked = true },
            )
        }

        composeRule.onNodeWithText("Notifications are blocked").assertIsDisplayed()
        composeRule
            .onNodeWithText("Android is no longer showing the permission dialog.", substring = true)
            .assertExists()
        composeRule.onNodeWithText("Grant permission").assertDoesNotExist()

        composeRule.onNodeWithText("Open app settings").performSemanticsAction(SemanticsActions.OnClick)

        assertTrue("once the dialog is gone, the action must lead to app settings via onAction", actionInvoked)
    }
}
