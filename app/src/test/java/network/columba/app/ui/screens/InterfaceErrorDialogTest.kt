package network.columba.app.ui.screens

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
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

/**
 * Layer B (interaction contract) for [InterfaceErrorDialog]: Robolectric over the real production composable
 * (`InterfaceManagementScreen.kt:1648-1684`). The dialog takes three values - `interfaceName`,
 * `errorMessage`, `onDismiss` - and reads nothing else, so the contract is: both strings reach the tree on
 * their own, in the right slot, and the single button routes to `onDismiss`.
 *
 * That the two strings land in separate nodes is the part worth pinning. This dialog is the only place the
 * user reads *why* an interface is broken, and both lines sit in the same `Column` (`:1663-1677`)
 * distinguished only by the caller's argument order: the screen passes `iface.name` and
 * `iface.getErrorMessage(...)` (`:562-574`), and the message values are plain literals produced in
 * `InterfaceManagementUtils.getErrorMessage` (`"Bluetooth Off"`, `"Permission Required"`,
 * `"Interface Offline"`) rather than resources. Concatenating the two into one Text, or passing the message
 * where the name belongs, is invisible to a "the dialog shows something" assertion - here each needle has to
 * appear as its own node, and the name needle cannot satisfy the message assertion.
 *
 * `onDismiss` is pinned once: the confirm button is the dialog's only exit, and the screen clears its
 * `errorDialogInterface` in response (`:573`). The recomposition test pins that the dialog is a pure
 * function of its arguments - the screen re-renders it with a fresh `getErrorMessage` result while it is
 * open, because Bluetooth state and the online snapshot both feed it (`:560-566`) - so a dialog that latched
 * the first message into `remember` would keep saying "Bluetooth Off" after the user turned Bluetooth on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InterfaceErrorDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val titleText = context.getString(R.string.iface_mgmt_interface_issue)

    /** Live argument for the recomposition test; the other tests render constants. */
    private val liveMessage = mutableStateOf("Bluetooth Off")

    /**
     * Both strings render, as three separate nodes, each exactly once: `onNodeWithText` fails on a
     * duplicate, and the needles are chosen so neither can satisfy the other's assertion.
     */
    @Test
    fun dialogShowsTheTitleNameAndMessageAsThreeSeparateNodes() {
        render("Yard Mesh", "Bluetooth Off")

        composeRule.onNodeWithText(titleText).assertIsDisplayed()
        composeRule.onNodeWithText("Yard Mesh").assertIsDisplayed()
        composeRule.onNodeWithText("Bluetooth Off").assertIsDisplayed()
    }

    /**
     * The dialog's one action, labelled from `iface_ok` (not `identity_ok`, which the Identity screen's
     * similar dialog uses): tapping it must raise `onDismiss` exactly once.
     */
    @Test
    fun okButtonRoutesToOnDismissOnce() {
        var dismisses = 0
        render("Laptop Tunnel", "Interface Offline", onDismiss = { dismisses++ })

        composeRule.onNodeWithText(context.getString(R.string.iface_ok)).performClick()

        assertEquals(1, dismisses)
    }

    /**
     * The message follows the arguments while the dialog stays open: the screen recomputes
     * `getErrorMessage(...)` on every state tick and re-renders this same dialog (`:560-574`), so the
     * visible explanation has to follow without the user closing and reopening it.
     */
    @Test
    fun messageFollowsTheArgumentsWhileTheDialogStaysOpen() {
        liveMessage.value = "Bluetooth Off"
        composeRule.setContent {
            MaterialTheme {
                InterfaceErrorDialog(
                    interfaceName = "Nearby Radio",
                    errorMessage = liveMessage.value,
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithText("Bluetooth Off").assertIsDisplayed()

        liveMessage.value = "Permission Required"

        composeRule.onNodeWithText("Permission Required").assertIsDisplayed()
        composeRule.onNodeWithText("Bluetooth Off").assertDoesNotExist()
        composeRule.onNodeWithText("Nearby Radio").assertIsDisplayed()
    }

    private fun render(
        interfaceName: String,
        errorMessage: String,
        onDismiss: () -> Unit = {},
    ) {
        composeRule.setContent {
            MaterialTheme {
                InterfaceErrorDialog(
                    interfaceName = interfaceName,
                    errorMessage = errorMessage,
                    onDismiss = onDismiss,
                )
            }
        }
        composeRule.waitForIdle()
    }
}
