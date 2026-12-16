package network.columba.app.ui.screens

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.NotificationSettingsState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * TOR-31: POST_NOTIFICATIONS must never be silently missed.
 *
 * Covers the user-reported bug: persisted `notificationsEnabled = true` with the
 * runtime permission denied used to leave the screen showing the master toggle
 * ON with no prompt and no warning, so incoming messages produced no
 * notifications and the user had to toggle off/on to get the system dialog.
 *
 * Contract under test:
 * - Entry with enabled && !granted (API 33+) surfaces a "Grant permission"
 *   affordance; permanently-denied routes to system app settings instead.
 * - Enabling the master toggle while denied requests the permission and never
 *   persists `enabled = true`.
 * - Permission state is re-read on ON_RESUME (grants/revocations via the
 *   system Settings UI have no launcher callback).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NotificationSettingsScreenPermissionTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** The screen state the recorded callbacks write through to, the way the real ViewModel does. */
    private val state = MutableStateFlow(NotificationSettingsState(isLoading = false))

    /** Every ViewModel persist/refusal the screen caused, in order. */
    private val persisted = mutableListOf<String>()

    private fun showScreen() {
        composeRule.setContent {
            NotificationSettingsScreen(
                onNavigateBack = {},
                state = state.collectAsState().value,
                onToggleNotificationsEnabled = { enabled ->
                    persisted += "saveNotificationsEnabled($enabled)"
                    state.value = state.value.copy(notificationsEnabled = enabled)
                },
                onSetNotificationPrivacyLevel = {},
                onToggleReceivedMessage = {},
                onToggleReceivedMessageFavorite = {},
                onToggleHeardAnnounce = {},
                onToggleAnnounceDirectOnly = {},
                onToggleAnnounceExcludeTcp = {},
                onToggleBleConnected = {},
                onToggleBleDisconnected = {},
                onMarkNotificationPermissionRequested = { persisted += "markNotificationPermissionRequested()" },
            )
        }
        composeRule.waitForIdle()
    }

    /** The exact persist/refusal sequence the screen caused. */
    private fun assertPersisted(expected: List<String>) {
        assertTrue(
            "expected the screen to persist $expected, got $persisted",
            persisted == expected,
        )
    }

    private fun setNotificationPermission(granted: Boolean) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        if (granted) {
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun assertPermissionRequestIntent(
        intent: Intent,
        reason: String,
    ) {
        assertNotNull(reason, intent)
        // ActivityResultRegistry routes RequestPermission through
        // Activity.requestPermissions; the platform (and Robolectric's shadow)
        // record it as this action + permission-names extra.
        assertEquals("android.content.pm.action.REQUEST_PERMISSIONS", intent.action)
        val requested = intent.getStringArrayExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES")
        assertTrue(
            "$reason: expected POST_NOTIFICATIONS, got ${requested?.contentToString()}",
            requested?.contentEquals(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) == true,
        )
    }

    /**
     * Result data the platform permission dialog returns for a granted
     * RequestPermission (parseResult reads the grant-results extra).
     */
    private fun permissionGrantResult() =
        Intent().putExtra(
            ActivityResultContracts.RequestMultiplePermissions.EXTRA_PERMISSION_GRANT_RESULTS,
            intArrayOf(PackageManager.PERMISSION_GRANTED),
        )

    // ========== Entry reconciliation (the TOR-31 repro) ==========

    @Test
    fun `enabled with denied permission surfaces grant permission prompt on entry`() {
        setNotificationPermission(granted = false)

        showScreen()

        composeRule.onNodeWithText("Grant permission").assertIsDisplayed()
    }

    @Test
    fun `enabled with granted permission shows no permission warning`() {
        setNotificationPermission(granted = true)

        showScreen()

        composeRule.onNodeWithText("Grant permission").assertDoesNotExist()
    }

    @Test
    fun `disabled with denied permission shows no permission warning`() {
        state.value = state.value.copy(notificationsEnabled = false)
        setNotificationPermission(granted = false)

        showScreen()

        composeRule.onNodeWithText("Grant permission").assertDoesNotExist()
    }

    // ========== Master toggle gating ==========

    @Test
    fun `enabling master toggle with denied permission requests permission without persisting enabled`() {
        state.value = state.value.copy(notificationsEnabled = false)
        setNotificationPermission(granted = false)

        showScreen()

        composeRule.onAllNodes(isToggleable())[0].performClick()
        composeRule.waitForIdle()

        val started = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertNotNull("Toggle-on while denied must launch the permission request", started)
        assertPermissionRequestIntent(started.intent, "Toggle-on while denied must launch the permission request")
        assertPersisted(emptyList())
        composeRule.onAllNodes(isToggleable())[0].assertIsOff()
    }

    @Test
    fun `granting permission from the toggle request persists enabled`() {
        state.value = state.value.copy(notificationsEnabled = false)
        setNotificationPermission(granted = false)

        showScreen()

        composeRule.onAllNodes(isToggleable())[0].performClick()
        composeRule.waitForIdle()
        val started = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertNotNull(started)

        setNotificationPermission(granted = true)
        shadowOf(composeRule.activity)
            .callOnActivityResult(started.requestCode, Activity.RESULT_OK, permissionGrantResult())
        composeRule.waitForIdle()

        assertPersisted(listOf("saveNotificationsEnabled(true)"))
        composeRule.onAllNodes(isToggleable())[0].assertIsOn()
    }

    // ========== Warning card actions ==========

    @Test
    fun `grant permission action launches notification permission request`() {
        setNotificationPermission(granted = false)

        showScreen()

        composeRule.onNodeWithText("Grant permission").performClick()
        composeRule.waitForIdle()

        val started = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertNotNull("Grant permission must launch the system permission dialog", started)
        assertPermissionRequestIntent(started.intent, "Grant permission must launch the system permission dialog")
    }

    @Test
    fun `denying permission from the warning card disables notifications and records the refusal`() {
        setNotificationPermission(granted = false)

        showScreen()

        composeRule.onNodeWithText("Grant permission").performClick()
        composeRule.waitForIdle()
        val started = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertNotNull(started)

        shadowOf(composeRule.activity).callOnActivityResult(started.requestCode, Activity.RESULT_CANCELED, null)
        composeRule.waitForIdle()

        // Never leave enabled=true persisted without the permission...
        // ...and remember the refusal so a later tap routes to app settings.
        assertPersisted(listOf("markNotificationPermissionRequested()", "saveNotificationsEnabled(false)"))
        composeRule.onNodeWithText("Grant permission").assertDoesNotExist()
    }

    @Test
    fun `permanently denied routes grant action to app settings instead of a dead-end dialog`() {
        // Persisted refusal + no rationale (Robolectric default) == permanently denied.
        state.value = state.value.copy(hasRequestedNotificationPermission = true)
        setNotificationPermission(granted = false)

        showScreen()

        composeRule.onNodeWithText("Open app settings").assertIsDisplayed()
        composeRule.onNodeWithText("Open app settings").performClick()
        composeRule.waitForIdle()

        val started = shadowOf(composeRule.activity).nextStartedActivity
        assertNotNull("Permanently denied must open system app settings", started)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.action)
        assertEquals("package:${composeRule.activity.packageName}", started.dataString)
    }

    @Test
    fun `master toggle with permanently denied permission opens app settings instead of dead-end dialog`() {
        state.value =
            state.value.copy(notificationsEnabled = false, hasRequestedNotificationPermission = true)
        setNotificationPermission(granted = false)

        showScreen()

        composeRule.onAllNodes(isToggleable())[0].performClick()
        composeRule.waitForIdle()

        val started = shadowOf(composeRule.activity).nextStartedActivity
        assertNotNull("Permanent denial must route toggle-on to app settings", started)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.action)
        assertPersisted(emptyList())
        composeRule.onAllNodes(isToggleable())[0].assertIsOff()
    }

    @Test
    fun `after denying from the card the master toggle still offers a way to grant`() {
        setNotificationPermission(granted = false)

        showScreen()

        composeRule.onNodeWithText("Grant permission").performClick()
        composeRule.waitForIdle()
        val started = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertNotNull(started)
        shadowOf(composeRule.activity).callOnActivityResult(started.requestCode, Activity.RESULT_CANCELED, null)
        composeRule.waitForIdle()

        // Denial disables notifications, which hides the card...
        composeRule.onNodeWithText("Grant permission").assertDoesNotExist()

        // ...but re-enabling must not dead-end in a dialog Android no longer shows.
        composeRule.onAllNodes(isToggleable())[0].performClick()
        composeRule.waitForIdle()

        val settings = shadowOf(composeRule.activity).nextStartedActivity
        assertNotNull("Toggle-on after permanent denial must open app settings", settings)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, settings.action)
    }

    // ========== Resume refresh ==========

    @Test
    fun `permission revoked while backgrounded resurfaces warning on resume`() {
        setNotificationPermission(granted = true)

        showScreen()
        composeRule.onNodeWithText("Grant permission").assertDoesNotExist()

        // User revokes the permission via system Settings while the app is backgrounded.
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        setNotificationPermission(granted = false)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Grant permission").assertIsDisplayed()
    }

    @Test
    fun `permission granted while backgrounded clears warning on resume`() {
        setNotificationPermission(granted = false)

        showScreen()
        composeRule.onNodeWithText("Grant permission").assertIsDisplayed()

        // User grants via system Settings (no launcher callback fires).
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        setNotificationPermission(granted = true)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Grant permission").assertDoesNotExist()
    }
}
