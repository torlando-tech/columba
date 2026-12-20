package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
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
 * Layer B for [BackgroundLocationPermissionBottomSheet]: the interaction contract.
 *
 * State in → UI out. The sheet exposes two callbacks —
 * [BackgroundLocationPermissionBottomSheet.onRequestPermission] (the Continue button)
 * and [BackgroundLocationPermissionBottomSheet.onDismiss] (the Not Now button, and the
 * sheet's own dismiss request when the user backs out instead of choosing). Each is
 * pinned to the control that fires it, and the two callbacks are asserted independent
 * of each other.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@OptIn(ExperimentalMaterial3Api::class)
class BackgroundLocationPermissionBottomSheetTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private fun string(resId: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(resId)

    @Test
    fun `continue button invokes onRequestPermission`() {
        var requested = false
        var dismissed = false

        composeRule.setContent {
            MaterialTheme {
                BackgroundLocationPermissionBottomSheet(
                    onDismiss = { dismissed = true },
                    onRequestPermission = { requested = true },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                )
            }
        }

        composeRule.onNodeWithText(string(R.string.bg_location_continue)).performClick()
        composeRule.waitForIdle()

        assertTrue("Continue must invoke onRequestPermission", requested)
        assertFalse("Continue must not invoke onDismiss", dismissed)
    }

    @Test
    fun `not now button invokes onDismiss`() {
        var requested = false
        var dismissed = false

        composeRule.setContent {
            MaterialTheme {
                BackgroundLocationPermissionBottomSheet(
                    onDismiss = { dismissed = true },
                    onRequestPermission = { requested = true },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                )
            }
        }

        composeRule.onNodeWithText(string(R.string.bg_location_not_now)).performClick()
        composeRule.waitForIdle()

        assertTrue("Not Now must invoke onDismiss", dismissed)
        assertFalse("Not Now must not invoke onRequestPermission", requested)
    }

    @Test
    fun `dismissing the sheet invokes onDismiss`() {
        var requested = false
        var dismissed = false

        composeRule.setContent {
            MaterialTheme {
                BackgroundLocationPermissionBottomSheet(
                    onDismiss = { dismissed = true },
                    onRequestPermission = { requested = true },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                )
            }
        }

        // A ModalBottomSheet routes its own dismiss request (back / scrim tap) through
        // the dialog window, not through the two buttons, so drive the dialog directly.
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue("Expected a bottom-sheet dialog window to dismiss", dialog != null)
        dialog!!.onBackPressed()
        composeRule.waitForIdle()

        assertTrue("Dismissing the sheet must invoke onDismiss", dismissed)
        assertFalse("Dismissing the sheet must not invoke onRequestPermission", requested)
    }
}
