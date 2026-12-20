package network.columba.app.ui.components

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.util.LocationPermissionManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) of the extraction-equivalence harness for
 * [PreciseLocationPermissionPrompt] — `plan-harness.md` §3.
 *
 * The prompt is a pure state→UI gate plus one callback: it must surface
 * [LocationPermissionBottomSheet] for exactly the state described in its KDoc
 * (sharing on, precision Precise, fine location missing, UI gate open, not
 * already dismissed) and never otherwise — the #991 nagging bug and the
 * approximate-radius/already-precise cases live here. Interactions: "Not Now"
 * persists a dismissal; "Enable Precise Location" requests FINE+COARSE, and the
 * request outcome decides whether a dismissal is persisted, whether the app
 * settings page is opened, and whether the sheet stays down across the
 * `ON_RESUME` the closing system chooser delivers (#855).
 *
 * Uses `createAndroidComposeRule<ComponentActivity>()` rather than the plain
 * `createComposeRule()` skeleton because the contract under test is a permission
 * launcher result: the request has to be observed and answered through the
 * activity's shadow, as in `NotificationSettingsScreenPermissionTest`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp", application = Application::class)
@OptIn(ExperimentalMaterial3Api::class)
class PreciseLocationPermissionPromptTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private var dismissCount = 0

    // ========== When the prompt may appear ==========

    @Test
    fun sharingEnabledPreciseRadiusWithApproximateOnlyPermission_showsSheet() {
        setLocationPermissions(fine = false, coarse = true)

        showPrompt()

        sheetTitle().assertIsDisplayed()
        composeTestRule.onNodeWithText(string(R.string.enable_precise_location)).assertIsDisplayed()
        composeTestRule.onNodeWithText(string(R.string.loc_perm_not_now)).assertIsDisplayed()
    }

    @Test
    fun sharingDisabled_neverShowsSheet() {
        // Issue #991: precision defaults to Precise while sharing defaults to off,
        // so the sharing gate is what keeps this prompt away from users who never
        // opted into location sharing.
        setLocationPermissions(fine = false, coarse = true)

        showPrompt(locationSharingEnabled = false)

        sheetTitle().assertDoesNotExist()
        assertEquals(0, dismissCount)
    }

    @Test
    fun uiGateClosed_neverShowsSheet() {
        setLocationPermissions(fine = false, coarse = true)

        showPrompt(enabled = false)

        sheetTitle().assertDoesNotExist()
    }

    @Test
    fun persistedDismissal_neverShowsSheet() {
        setLocationPermissions(fine = false, coarse = true)

        showPrompt(dismissed = true)

        sheetTitle().assertDoesNotExist()
    }

    @Test
    fun approximateRadiusSelected_neverShowsSheet() {
        // The user deliberately chose a coarse radius: precise access is not what
        // they asked for, so there is nothing to upgrade.
        setLocationPermissions(fine = false, coarse = true)

        showPrompt(locationPrecisionRadius = APPROXIMATE_RADIUS_METERS)

        sheetTitle().assertDoesNotExist()
    }

    @Test
    fun fineLocationAlreadyGranted_neverShowsSheet() {
        setLocationPermissions(fine = true, coarse = true)

        showPrompt()

        sheetTitle().assertDoesNotExist()
    }

    // ========== Sheet interactions ==========

    @Test
    fun notNow_firesDismissalExactlyOnce() {
        setLocationPermissions(fine = false, coarse = true)
        showPrompt()

        composeTestRule.onNodeWithText(string(R.string.loc_perm_not_now)).performClick()
        composeRule.waitForIdle()

        assertEquals(1, dismissCount)
        sheetTitle().assertDoesNotExist()
    }

    @Test
    fun enablePreciseLocation_requestsFineAndCoarseLocation() {
        setLocationPermissions(fine = false, coarse = true)
        showPrompt()

        composeTestRule.onNodeWithText(string(R.string.enable_precise_location)).performClick()
        composeRule.waitForIdle()

        val requested = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertNotNull("'Enable Precise Location' must launch the system permission dialog", requested)
        assertEquals(REQUEST_PERMISSIONS_ACTION, requested.intent.action)
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            requested.intent.getStringArrayExtra(REQUEST_PERMISSIONS_NAMES_EXTRA)?.toList(),
        )
        assertEquals("Starting the request must not itself persist a dismissal", 0, dismissCount)
    }

    @Test
    fun decliningTheRequest_persistsDismissalAndOpensAppSettings() {
        // Robolectric reports no rationale, i.e. Android will not show the in-app
        // dialog again — the documented fallback is the app's settings page.
        setLocationPermissions(fine = false, coarse = true)
        showPrompt()
        composeTestRule.onNodeWithText(string(R.string.enable_precise_location)).performClick()
        composeRule.waitForIdle()
        val request = shadowOf(composeRule.activity).nextStartedActivityForResult

        shadowOf(composeRule.activity).callOnActivityResult(request.requestCode, Activity.RESULT_CANCELED, null)
        composeRule.waitForIdle()

        assertEquals(1, dismissCount)
        val settings = shadowOf(composeRule.activity).nextStartedActivity
        assertNotNull("A suppressed permission dialog must fall back to app settings", settings)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, settings.action)
        assertEquals("package:${application().packageName}", settings.dataString)
    }

    @Test
    fun decliningWithRationaleAvailable_dismissesOnceWithoutOpeningSettings() {
        // A plain decline (Android would show the in-app rationale again) must
        // settle with a single dismissal and stay inside the app: routing to the
        // app-details page after *every* decline would pass the suppressed-dialog
        // test alone.
        setLocationPermissions(fine = false, coarse = true)
        showPrompt()
        composeTestRule.onNodeWithText(string(R.string.enable_precise_location)).performClick()
        composeRule.waitForIdle()
        val request = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertEquals(REQUEST_PERMISSIONS_ACTION, shadowOf(composeRule.activity).nextStartedActivity?.action)
        shadowOf(application().packageManager)
            .setShouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION, true)

        shadowOf(composeRule.activity)
            .callOnActivityResult(request.requestCode, Activity.RESULT_CANCELED, grantResult(PackageManager.PERMISSION_DENIED))
        composeRule.waitForIdle()

        assertEquals(1, dismissCount)
        assertEquals(null, shadowOf(composeRule.activity).nextStartedActivity)
    }

    @Test
    fun grantingFineLocation_doesNotPersistDismissal() {
        // `fineGranted` is `grants[FINE] == true || hasFineLocationPermission()`.
        // Under Robolectric at sdk 34 the map operand is always empty — on API 30+
        // `RequestMultiplePermissions.parseResult` reads the PermissionController
        // result structure, and a probe of `parseResult(RESULT_OK, intentWithBothExtras)`
        // returns `{}` — so this pins the permission-check operand, and the map
        // operand is covered only on device (see the issue 030 findings note).
        setLocationPermissions(fine = false, coarse = true)
        showPrompt()
        composeTestRule.onNodeWithText(string(R.string.enable_precise_location)).performClick()
        composeRule.waitForIdle()
        val request = shadowOf(composeRule.activity).nextStartedActivityForResult
        // Robolectric keeps a `startActivityForResult` entry in both its plain
        // and its for-result queue, so the plain one is drained here; without
        // this the assertion below would re-read this very request and report a
        // second permission dialog that never happened.
        assertEquals(REQUEST_PERMISSIONS_ACTION, shadowOf(composeRule.activity).nextStartedActivity?.action)

        setLocationPermissions(fine = true, coarse = true)
        shadowOf(composeRule.activity)
            .callOnActivityResult(request.requestCode, Activity.RESULT_OK, grantResult(PackageManager.PERMISSION_GRANTED))
        composeRule.waitForIdle()

        assertEquals(0, dismissCount)
        assertEquals(null, shadowOf(composeRule.activity).nextStartedActivity)
    }

    @Test
    fun resumeAfterDecline_doesNotReShowSheet() {
        // Issue #855: the system chooser closing delivers an ON_RESUME in the same
        // frame as the decline callback. Without the local guard the resume-driven
        // re-evaluation would re-show the sheet before the persisted dismissal
        // arrives, trapping the user in a loop.
        setLocationPermissions(fine = false, coarse = true)
        showPrompt()
        composeTestRule.onNodeWithText(string(R.string.enable_precise_location)).performClick()
        composeRule.waitForIdle()
        val request = shadowOf(composeRule.activity).nextStartedActivityForResult
        shadowOf(composeRule.activity).callOnActivityResult(request.requestCode, Activity.RESULT_CANCELED, null)
        composeRule.waitForIdle()

        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.waitForIdle()

        sheetTitle().assertDoesNotExist()
        assertEquals(1, dismissCount)
    }

    private fun showPrompt(
        locationSharingEnabled: Boolean = true,
        locationPrecisionRadius: Int = LocationPermissionManager.PRECISE_PRECISION_RADIUS,
        enabled: Boolean = true,
        dismissed: Boolean = false,
    ) {
        composeRule.setContent {
            PreciseLocationPermissionPrompt(
                locationSharingEnabled = locationSharingEnabled,
                locationPrecisionRadius = locationPrecisionRadius,
                enabled = enabled,
                dismissed = dismissed,
                onDismiss = { dismissCount++ },
            )
        }
        composeRule.waitForIdle()
    }

    private fun sheetTitle() = composeTestRule.onNodeWithText(string(R.string.location_precise_title))

    private fun setLocationPermissions(
        fine: Boolean,
        coarse: Boolean,
    ) {
        val shadow = shadowOf(application())
        if (fine) {
            shadow.grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        } else {
            shadow.denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (coarse) {
            shadow.grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        } else {
            shadow.denyPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }

    /**
     * Result data the platform permission dialog returns for a FINE + COARSE
     * request: both permission names travel with the grant array, which is what
     * `RequestMultiplePermissions.parseResult` zips below API 30. On API 30+ the
     * platform answers with a `PermissionController` result structure instead of
     * these extras, so at sdk 34 the parsed map stays empty and the tests that
     * deliver this data exercise the permission-check operand only.
     */
    private fun grantResult(grant: Int): Intent {
        val intent = Intent()
        intent.putStringArrayListExtra(
            ActivityResultContracts.RequestMultiplePermissions.EXTRA_PERMISSIONS,
            arrayListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
        intent.putExtra(
            ActivityResultContracts.RequestMultiplePermissions.EXTRA_PERMISSION_GRANT_RESULTS,
            intArrayOf(grant, grant),
        )
        return intent
    }

    private fun application() = ApplicationProvider.getApplicationContext<Application>()

    private fun string(resId: Int): String = application().getString(resId)

    private companion object {
        const val APPROXIMATE_RADIUS_METERS = 5_000
        const val REQUEST_PERMISSIONS_ACTION = "android.content.pm.action.REQUEST_PERMISSIONS"
        const val REQUEST_PERMISSIONS_NAMES_EXTRA = "android.content.pm.extra.REQUEST_PERMISSIONS_NAMES"
    }
}
