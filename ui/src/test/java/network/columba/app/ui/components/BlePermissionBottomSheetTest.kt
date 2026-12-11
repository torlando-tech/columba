package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * Layer B for [BlePermissionBottomSheet]: the interaction contract.
 *
 * The existing coverage for this sheet only checked action visibility at a large
 * font; these tests pin the callbacks each control fires and that the optional
 * [BlePermissionBottomSheet.rationale] / [BlePermissionBottomSheet.primaryActionLabel]
 * overrides actually reach the rendered tree (falling back to the default strings
 * when omitted).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@OptIn(ExperimentalMaterial3Api::class)
class BlePermissionBottomSheetTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private fun string(resId: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(resId)

    @Test
    fun `grant permissions button invokes onRequestPermissions`() {
        var requested = false
        var dismissed = false

        composeRule.setContent {
            MaterialTheme {
                BlePermissionBottomSheet(
                    onDismiss = { dismissed = true },
                    onRequestPermissions = { requested = true },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                )
            }
        }

        composeRule.onNodeWithText(string(R.string.ble_ctrl_grant_permissions)).performClick()
        composeRule.waitForIdle()

        assertTrue("Grant Permissions must invoke onRequestPermissions", requested)
        assertFalse("Grant Permissions must not invoke onDismiss", dismissed)
    }

    @Test
    fun `not now button invokes onDismiss`() {
        var requested = false
        var dismissed = false

        composeRule.setContent {
            MaterialTheme {
                BlePermissionBottomSheet(
                    onDismiss = { dismissed = true },
                    onRequestPermissions = { requested = true },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                )
            }
        }

        composeRule.onNodeWithText(string(R.string.ble_perm_not_now)).performClick()
        composeRule.waitForIdle()

        assertTrue("Not Now must invoke onDismiss", dismissed)
        assertFalse("Not Now must not invoke onRequestPermissions", requested)
    }

    @Test
    fun `default rationale renders when none supplied`() {
        composeRule.setContent {
            MaterialTheme {
                BlePermissionBottomSheet(
                    onDismiss = {},
                    onRequestPermissions = {},
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                )
            }
        }

        composeRule.onNodeWithText(string(R.string.ble_perm_rationale)).assertIsDisplayed()
    }

    @Test
    fun `custom rationale replaces the default`() {
        val custom = "BLE is off, tap to enable"

        composeRule.setContent {
            MaterialTheme {
                BlePermissionBottomSheet(
                    onDismiss = {},
                    onRequestPermissions = {},
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    rationale = custom,
                )
            }
        }

        composeRule.onNodeWithText(custom).assertIsDisplayed()
        composeRule
            .onNodeWithText(string(R.string.ble_perm_rationale))
            .assertDoesNotExist()
    }

    @Test
    fun `custom primary action label replaces the default`() {
        composeRule.setContent {
            MaterialTheme {
                BlePermissionBottomSheet(
                    onDismiss = {},
                    onRequestPermissions = {},
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    primaryActionLabel = "Turn On Bluetooth",
                )
            }
        }

        composeRule.onNodeWithText("Turn On Bluetooth").assertIsDisplayed()
        composeRule
            .onNodeWithText(string(R.string.ble_ctrl_grant_permissions))
            .assertDoesNotExist()
    }

    @Test
    fun `dismissing the sheet invokes onDismiss`() {
        var requested = false
        var dismissed = false

        composeRule.setContent {
            MaterialTheme {
                BlePermissionBottomSheet(
                    onDismiss = { dismissed = true },
                    onRequestPermissions = { requested = true },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                )
            }
        }

        val dialog = ShadowDialog.getLatestDialog()
        assertTrue("Expected a bottom-sheet dialog window to dismiss", dialog != null)
        dialog!!.onBackPressed()
        composeRule.waitForIdle()

        assertTrue("Dismissing the sheet must invoke onDismiss", dismissed)
        assertFalse("Dismissing the sheet must not invoke onRequestPermissions", requested)
    }
}
