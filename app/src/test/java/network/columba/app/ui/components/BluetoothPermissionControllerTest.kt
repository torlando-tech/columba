package network.columba.app.ui.components

import android.app.Application
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Layer B for `rememberBluetoothPermissionController`
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the contract of the two
 * lambdas the hook hands out, plus the two branches of the sheet it drives.
 *
 * The rule under test: a click acts immediately when Bluetooth permissions are
 * already granted, and otherwise opens the rationale sheet without acting. From the
 * sheet, a first-time request goes out through the permission launcher, while a click
 * after an earlier request routes to the app's system-settings page instead — which is
 * observable as an `ACTION_APPLICATION_DETAILS_SETTINGS` intent. "Not Now" just closes
 * the sheet with neither side effect.
 *
 * Permissions are driven through Robolectric's grant state, not mocks, so the
 * production `BlePermissionManager.checkPermissionStatus` call is really exercised.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BluetoothPermissionControllerTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val enableRequests = mutableListOf<Context>()
    private val settingsRequests = mutableListOf<Context>()

    @Before
    fun resetPersistedRequestFlag() {
        // Robolectric's grant state starts ungranted, which is the denied case tested here.
        clearPermissionsRequestedOnce()
    }

    @After
    fun clearPersistedRequestFlag() {
        clearPermissionsRequestedOnce()
    }

    @Test
    fun `enable click acts immediately when bluetooth is already granted`() {
        shadowOf(composeRule.activity.application).grantPermissions(*BLE_REQUIRED_PERMISSIONS)
        renderHost()

        composeRule.onNodeWithText(HOST_ENABLE).performClick()
        composeRule.waitForIdle()

        assertEquals("onEnableRequested must fire once", 1, enableRequests.size)
        assertSheetClosed()
    }

    @Test
    fun `settings click acts immediately when bluetooth is already granted`() {
        shadowOf(composeRule.activity.application).grantPermissions(*BLE_REQUIRED_PERMISSIONS)
        renderHost()

        composeRule.onNodeWithText(HOST_SETTINGS).performClick()
        composeRule.waitForIdle()

        assertEquals("onOpenSettingsRequested must fire once", 1, settingsRequests.size)
        assertSheetClosed()
    }

    @Test
    fun `enable click opens the rationale sheet instead of acting when permissions are missing`() {
        renderHost()

        composeRule.onNodeWithText(HOST_ENABLE).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(SHEET_TITLE).assertIsDisplayed()
        assertEquals("nothing may be enabled while permissions are missing", 0, enableRequests.size)
    }

    @Test
    fun `first request asks for permissions rather than jumping to system settings`() {
        renderHost()
        composeRule.onNodeWithText(HOST_SETTINGS).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(ACTION_GRANT).performClick()
        composeRule.waitForIdle()

        assertSheetClosed()
        val started = generateSequence { shadowOf(composeRule.activity).nextStartedActivity }.toList()
        assertTrue(
            "a first request must not open the app-settings page, started $started",
            started.none { it.isAppSettingsIntent() },
        )

        val requested = shadowOf(composeRule.activity).lastRequestedPermission
        assertTrue(
            "the first-request action must ask for the Bluetooth runtime permissions, got " +
                requested?.requestedPermissions?.toList(),
            requested != null &&
                requested.requestedPermissions.toSet() == BLE_REQUIRED_PERMISSIONS.toSet(),
        )
    }

    @Test
    fun `after an earlier request the sheet routes to the app settings page`() {
        markPermissionsRequestedOnce()
        renderHost()
        composeRule.onNodeWithText(HOST_ENABLE).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(ACTION_SETTINGS).performClick()
        composeRule.waitForIdle()

        val started = shadowOf(composeRule.activity).nextStartedActivity
        assertTrue(
            "the app-settings page must be started, got $started",
            started != null && started.isAppSettingsIntent(),
        )
        assertEquals("nothing may be enabled while permissions are missing", 0, enableRequests.size)
        assertSheetClosed()
    }

    @Test
    fun `dismissing the sheet fires no request and opens nothing`() {
        renderHost()
        composeRule.onNodeWithText(HOST_ENABLE).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(SHEET_DISMISS).performClick()
        composeRule.waitForIdle()

        assertSheetClosed()
        assertEquals(0, enableRequests.size)
        assertEquals(0, settingsRequests.size)
        assertNull(shadowOf(composeRule.activity).nextStartedActivity)
    }

    private fun renderHost() {
        composeRule.setContent {
            MaterialTheme {
                PermissionControllerProbe(
                    onEnableRequested = { enableRequests += it },
                    onOpenSettingsRequested = { settingsRequests += it },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun assertSheetClosed() {
        composeRule.onNodeWithText(SHEET_TITLE).assertDoesNotExist()
    }

    private fun Intent.isAppSettingsIntent(): Boolean =
        action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS &&
            data?.scheme == "package" &&
            data?.schemeSpecificPart == composeRule.activity.packageName
}

@Composable
private fun PermissionControllerProbe(
    onEnableRequested: (Context) -> Unit,
    onOpenSettingsRequested: (Context) -> Unit,
) {
    val controller =
        rememberBluetoothPermissionController(
            onEnableRequested = onEnableRequested,
            onOpenSettingsRequested = onOpenSettingsRequested,
        )
    Column {
        Button(onClick = controller.onEnableClick) { Text(HOST_ENABLE) }
        Button(onClick = controller.onOpenSettingsClick) { Text(HOST_SETTINGS) }
    }
}

private const val HOST_ENABLE = "host enable bluetooth"

private const val HOST_SETTINGS = "host open bluetooth settings"
