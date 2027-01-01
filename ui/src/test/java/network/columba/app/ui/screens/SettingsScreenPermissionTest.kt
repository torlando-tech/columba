package network.columba.app.ui.screens

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.R
import network.columba.app.viewmodel.SettingsCardId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * TOR-31 permission flow of the embedded notification card in [SettingsScreen].
 *
 * The notification card now owns the expanded body that used to be the separate
 * notification-settings screen, so the POST_NOTIFICATIONS contract lives in
 * [SettingsScreen] and is exercised here through the host activity's real
 * `ActivityResultRegistry`:
 *
 * - Entry with `notificationsEnabled && !granted` (API 33+) surfaces a "Grant
 *   permission" warning inside the expanded card; permanently-denied routes to
 *   system app settings instead.
 * - Enabling the master toggle while denied requests the permission and never
 *   persists `enabled = true`; a grant persists `enabled = true`.
 * - Denying from the warning records the refusal and turns notifications off.
 * - Permission state is re-read on `ON_RESUME` (grants/revocations through the
 *   system Settings UI have no launcher callback).
 *
 * `createAndroidComposeRule<ComponentActivity>()` rather than the plain rule so the
 * request can be observed and answered through the activity's shadow; the harness
 * therefore leaves `LocalActivityResultRegistryOwner` to the activity.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class SettingsScreenPermissionTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private fun settingsHarness(
        notificationsEnabled: Boolean = true,
        hasRequested: Boolean = false,
        privacyLevel: NotificationPrivacyLevel = NotificationPrivacyLevel.FULL,
    ): SettingsScreenHarness {
        val initialState =
            SettingsScreenHarness
                .stateWithCardsExpanded(SettingsCardId.NOTIFICATIONS)
                .copy(
                    notificationsEnabled = notificationsEnabled,
                    hasRequestedNotificationPermission = hasRequested,
                    notificationPrivacyLevel = privacyLevel,
                )
        return SettingsScreenHarness(
            composeRule,
            initialState,
            recordPermissionLaunches = false,
        )
    }

    private fun assertActionShown(text: String) {
        composeRule.onNodeWithText(text).performScrollTo().assertIsDisplayed()
    }

    private fun confirmDisclosure() {
        composeRule.onNodeWithText("Choose what appears on your lock screen", substring = true).assertExists()
        composeRule.onNodeWithText("Continue").performClick()
        composeRule.waitForIdle()
    }

    private fun tapAction(text: String) {
        composeRule.onNodeWithText(text).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    private fun tapMasterSwitch() {
        val toggle = composeRule.onAllNodes(hasRole(Role.Switch))[0]
        toggle.performScrollTo()
        toggle.performClick()
        composeRule.waitForIdle()
    }

    /** The notification master switch: first `Switch` in tree order (see SettingsScreenTest). */
    private fun masterSwitch() = composeRule.onAllNodes(hasRole(Role.Switch))[0]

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
        assertEquals("android.content.pm.action.REQUEST_PERMISSIONS", intent.action)
        val requested = intent.getStringArrayExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES")
        assertTrue(
            "$reason: expected POST_NOTIFICATIONS, got ${requested?.contentToString()}",
            requested?.contentEquals(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) == true,
        )
    }

    /**
     * Result data the platform permission dialog returns for a granted
     * RequestPermission (`parseResult` reads the grant-results extra).
     */
    private fun permissionGrantResult() =
        Intent().putExtra(
            ActivityResultContracts.RequestMultiplePermissions.EXTRA_PERMISSION_GRANT_RESULTS,
            intArrayOf(PackageManager.PERMISSION_GRANTED),
        )

    private fun grantLabel() = ApplicationProvider.getApplicationContext<Application>().getString(R.string.notif_perm_grant)

    private fun openSettingsLabel() = ApplicationProvider.getApplicationContext<Application>().getString(R.string.notif_perm_open_settings)

    private fun hasRole(role: Role): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    // ========== Entry reconciliation (the TOR-31 repro) ==========

    @Test
    fun enabledWithDeniedPermission_surfacesGrantPromptOnEntry() {
        setNotificationPermission(granted = false)

        settingsHarness().show()

        assertActionShown(grantLabel())
    }

    @Test
    fun enabledWithGrantedPermission_showsNoPermissionWarning() {
        setNotificationPermission(granted = true)

        settingsHarness().show()

        composeRule.onNodeWithText(grantLabel()).assertDoesNotExist()
    }

    @Test
    fun disabledWithDeniedPermission_showsNoPermissionWarning() {
        setNotificationPermission(granted = false)

        settingsHarness(notificationsEnabled = false).show()

        composeRule.onNodeWithText(grantLabel()).assertDoesNotExist()
    }

    // ========== Master toggle gating ==========

    @Test
    fun enablingMasterToggleWithoutPermission_requestsPermissionWithoutPersistingEnabled() {
        setNotificationPermission(granted = false)

        val harness = settingsHarness(notificationsEnabled = false)
        harness.show()
        tapMasterSwitch()
        confirmDisclosure()

        val started = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertNotNull("Toggle-on while denied must launch the permission request", started)
        assertPermissionRequestIntent(
            started.intent,
            "Toggle-on while denied must launch the permission request",
        )
        assertEquals(emptyList<Boolean>(), harness.notificationPersistence)
        masterSwitch().assertIsOff()
    }

    @Test
    fun disclosurePrivacyChoice_isSavedBeforePermissionRequest() {
        setNotificationPermission(granted = false)

        val harness = settingsHarness(notificationsEnabled = false)
        val save = kotlinx.coroutines.CompletableDeferred<Boolean>()
        harness.pendingPrivacySave = save
        harness.show()
        tapMasterSwitch()
        composeRule
            .onAllNodes(hasRole(Role.RadioButton) and hasText("Name only", substring = true) and isEnabled())[0]
            .performClick()
        composeRule.onNodeWithText("Continue").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(NotificationPrivacyLevel.NAME_ONLY), harness.notificationPrivacySelections)
        assertNull(shadowOf(composeRule.activity).nextStartedActivityForResult)
        assertTrue(save.complete(true))
        composeRule.waitForIdle()
        val started = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertNotNull(started)
        assertPermissionRequestIntent(started.intent, "Disclosure must still request notification permission")
        assertNull(shadowOf(composeRule.activity).nextStartedActivityForResult)
    }

    @Test
    fun failedPrivacySaveDoesNotRequestPermission() {
        setNotificationPermission(granted = false)

        val harness = settingsHarness(notificationsEnabled = false)
        harness.show()
        val initialLevel = harness.state.value.notificationPrivacyLevel
        tapMasterSwitch()
        harness.privacySaveResult = false
        composeRule
            .onAllNodes(hasRole(Role.RadioButton) and hasText("Name only", substring = true) and isEnabled())[0]
            .performClick()
        composeRule.onNodeWithText("Continue").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(NotificationPrivacyLevel.NAME_ONLY), harness.notificationPrivacySelections)
        assertEquals(initialLevel, harness.state.value.notificationPrivacyLevel)
        assertNull(shadowOf(composeRule.activity).nextStartedActivityForResult)
        composeRule.onNodeWithText("Could not save your choice", substring = true).assertExists()
    }

    @Test
    fun confirmedRequestWaitsForResumeWhenSaveFinishesInBackground() {
        setNotificationPermission(granted = false)
        val harness = settingsHarness(notificationsEnabled = false)
        val save = kotlinx.coroutines.CompletableDeferred<Boolean>()
        harness.pendingPrivacySave = save
        harness.show()
        tapMasterSwitch()
        confirmDisclosure()
        val activity = shadowOf(composeRule.activity)
        val scenario = composeRule.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        composeRule.runOnUiThread { save.complete(true) }
        assertNull(activity.nextStartedActivityForResult)
        scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.waitForIdle()
        val started = activity.nextStartedActivityForResult
        assertNotNull(started)
        assertPermissionRequestIntent(started.intent, "Resume should continue the confirmed request")
        assertNull(activity.nextStartedActivityForResult)
    }

    @Test
    fun cancellingPendingSaveSuppressesPermissionRequest() {
        setNotificationPermission(granted = false)
        val harness = settingsHarness(notificationsEnabled = false)
        val save = kotlinx.coroutines.CompletableDeferred<Boolean>()
        harness.pendingPrivacySave = save
        harness.show()
        tapMasterSwitch()
        confirmDisclosure()
        assertEquals(listOf(NotificationPrivacyLevel.FULL), harness.notificationPrivacySelections)
        assertNull(shadowOf(composeRule.activity).nextStartedActivityForResult)
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()
        assertTrue(save.complete(true))
        composeRule.waitForIdle()
        assertNull(shadowOf(composeRule.activity).nextStartedActivityForResult)
    }

    @Test
    fun grantingPermissionFromToggleRequest_persistsEnabled() {
        setNotificationPermission(granted = false)

        val harness = settingsHarness(notificationsEnabled = false)
        harness.show()
        tapMasterSwitch()
        confirmDisclosure()

        val started = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertNotNull(started)

        setNotificationPermission(granted = true)
        shadowOf(composeRule.activity)
            .callOnActivityResult(started.requestCode, Activity.RESULT_OK, permissionGrantResult())
        composeRule.waitForIdle()

        assertEquals(listOf(true), harness.notificationPersistence)
        masterSwitch().assertIsOn()
    }

    // ========== Warning card actions ==========

    @Test
    fun grantPermissionAction_launchesNotificationPermissionRequest() {
        setNotificationPermission(granted = false)

        settingsHarness().show()
        tapAction(grantLabel())
        confirmDisclosure()

        val started = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertNotNull("Grant permission must launch the system permission dialog", started)
        assertPermissionRequestIntent(
            started.intent,
            "Grant permission must launch the system permission dialog",
        )
    }

    @Test
    fun denyingPermissionFromWarning_disablesNotificationsAndRecordsRefusal() {
        setNotificationPermission(granted = false)

        val harness = settingsHarness()
        harness.show()
        tapAction(grantLabel())
        confirmDisclosure()

        val started = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertNotNull(started)

        shadowOf(composeRule.activity).callOnActivityResult(started.requestCode, Activity.RESULT_CANCELED, null)
        composeRule.waitForIdle()

        assertEquals(
            "a refusal must be remembered so later taps route to system settings",
            listOf("markNotificationPermissionRequested()"),
            harness.permissionRequestMarks,
        )
        assertEquals(
            "enabled=true must never stay persisted after a denial",
            listOf(false),
            harness.notificationPersistence,
        )
        composeRule.onNodeWithText(grantLabel()).assertDoesNotExist()
    }

    @Test
    fun permanentlyDenied_routesGrantActionToAppSettings() {
        // Persisted refusal + no rationale (Robolectric default) == permanently denied.
        setNotificationPermission(granted = false)

        settingsHarness(hasRequested = true).show()

        assertActionShown(openSettingsLabel())
        tapAction(openSettingsLabel())

        val started = shadowOf(composeRule.activity).nextStartedActivity
        assertNotNull("Permanently denied must open system app settings", started)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.action)
        assertEquals("package:${composeRule.activity.packageName}", started.dataString)
    }

    @Test
    fun masterToggleWithPermanentlyDeniedPermission_opensAppSettings() {
        setNotificationPermission(granted = false)

        val harness = settingsHarness(notificationsEnabled = false, hasRequested = true)
        harness.show()
        tapMasterSwitch()

        val started = shadowOf(composeRule.activity).nextStartedActivity
        assertNotNull("Permanent denial must route toggle-on to app settings", started)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.action)
        assertEquals(emptyList<Boolean>(), harness.notificationPersistence)
        masterSwitch().assertIsOff()
    }

    @Test
    fun afterDenyingFromCard_masterToggleStillOffersGrantPath() {
        setNotificationPermission(granted = false)

        val harness = settingsHarness()
        harness.show()
        tapAction(grantLabel())
        confirmDisclosure()

        val started = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertNotNull(started)
        shadowOf(composeRule.activity).callOnActivityResult(started.requestCode, Activity.RESULT_CANCELED, null)
        composeRule.waitForIdle()

        // Denial disables notifications, which hides the warning card...
        composeRule.onNodeWithText(grantLabel()).assertDoesNotExist()

        // ...but re-enabling must not dead-end in a dialog Android no longer shows.
        tapMasterSwitch()

        val settings = shadowOf(composeRule.activity).nextStartedActivity
        assertNotNull("Toggle-on after permanent denial must open app settings", settings)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, settings.action)
        assertEquals(listOf(false), harness.notificationPersistence)
    }

    // ========== Resume refresh ==========

    @Test
    fun permissionRevokedWhileBackgrounded_resurfacesWarningOnResume() {
        setNotificationPermission(granted = true)

        settingsHarness().show()
        composeRule.onNodeWithText(grantLabel()).assertDoesNotExist()

        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        setNotificationPermission(granted = false)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.waitForIdle()

        assertActionShown(grantLabel())
    }

    @Test
    fun permissionGrantedWhileBackgrounded_clearsWarningOnResume() {
        setNotificationPermission(granted = false)

        settingsHarness().show()
        assertActionShown(grantLabel())

        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        setNotificationPermission(granted = true)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.waitForIdle()

        composeRule.onNodeWithText(grantLabel()).assertDoesNotExist()
    }
}
