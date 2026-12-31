package network.columba.app.ui.screens

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.snapshotAllWindows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivity
import java.io.File

/**
 * Layer A of the UI extraction harness for [QrScannerScreen] (issue 093): the semantics tree of
 * every state the screen reaches without a working camera, recorded as text under
 * `ui/src/test/resources/semantics/`.
 *
 * The screen keeps no ViewModel-backed state: [ContactsViewModel] is consulted only inside the
 * QR-decode callbacks, which need camera frames the harness cannot feed. So every state here is
 * driven by the two inputs the composable does read - the CAMERA permission (Robolectric's
 * grant/deny table) and the result handed back to its permission launcher - and the mock is left
 * strict with no stubs, because a stub that composition never calls would hide a re-wire.
 *
 * 1. `permissionRequired` - the state a fresh install shows; CAMERA is not granted in Robolectric,
 *    so this is also what the `DisposableEffect` auto-launch leaves on screen.
 * 2. `permissionDeniedAfterRefusal` - reached by pressing `Grant Permission` and then denying the
 *    request it issued. The heading *and* the action both change (`Open Settings` replaces `Grant
 *    Permission`), which is the part of this screen's contract a golden earns.
 * 3. `cameraUnavailableAfterGrant` - CAMERA granted, CameraX resolves and then fails to bind, so
 *    the screen lands on the COLUMBA-BA error card. [initializeCameraProvider] exists because that
 *    failure used to crash the app; this golden pins that it surfaces through the composable.
 *
 * The dialogs behind a successful scan (add-contact confirmation, contact already exists) are not
 * characterizable from the screen: `QrCodeAnalyzer.analyze` only runs on real `ImageProxy` frames,
 * so no seam reaches `showConfirmationDialog` without touching production. The confirmation dialog
 * is characterized on its own in `AddContactConfirmationDialogTest`.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite these files instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class QrScannerScreenSemanticsTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun permissionRequired_matchesSemanticsSnapshot() {
        setCameraPermission(granted = false)
        composeRule.setContent { QrScannerScreen(
                grantedCameraPermission = cameraPermissionGranted,
                permissionRationaleRes = network.columba.app.ui.R.string.camera_permission_rationale,
                decodeQrPayload = { null },
                checkContactExists = { null },
                addContactFromQrCode = { _, _ -> true },
            ) }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(res(R.string.qr_scanner_title)).assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.qr_scanner_camera_permission_required)).assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.qr_scanner_grant_permission)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(res(R.string.back)).assertIsDisplayed()
        // Denied-state affordance and camera chrome must be absent here.
        composeRule.onNodeWithText(res(R.string.qr_scanner_open_settings)).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(res(R.string.qr_scanner_turn_on_flash)).assertDoesNotExist()
        composeRule.onNodeWithText(res(R.string.qr_scanner_hint)).assertDoesNotExist()
        composeRule.onNodeWithText(CAMERA_UNAVAILABLE_MESSAGE).assertDoesNotExist()

        assertSnapshot(
            "QrScannerScreen-permissionRequired",
            "QrScannerScreen(onBackClick=..., contactsViewModel=strict): CAMERA permission denied, " +
                "no launcher result yet -> prompt with 'Grant Permission', no camera chrome",
        )
    }

    @Test
    fun permissionDeniedAfterRefusal_matchesSemanticsSnapshot() {
        setCameraPermission(granted = false)
        composeRule.setContent { QrScannerScreen(
                grantedCameraPermission = cameraPermissionGranted,
                permissionRationaleRes = network.columba.app.ui.R.string.camera_permission_rationale,
                decodeQrPayload = { null },
                checkContactExists = { null },
                addContactFromQrCode = { _, _ -> true },
            ) }
        composeRule.waitForIdle()

        // The screen auto-launches one CAMERA request during composition, so answering "the pending
        // request" would prove only that the auto-launch happened, not that the button works.
        val pendingBeforePress = QrScannerPermissionRequests.latest(composeRule.activity)
        composeRule.onNodeWithText(res(R.string.qr_scanner_grant_permission)).performClick()
        composeRule.waitForIdle()
        val pressed =
            QrScannerPermissionRequests.requireIssuedByPress(
                composeRule.activity,
                pendingBeforePress,
                "Grant Permission",
            )
        deliverPermissionResult(pressed, granted = false)

        composeRule.onNodeWithText(res(R.string.qr_scanner_camera_permission_denied)).assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.qr_scanner_open_settings)).assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.qr_scanner_grant_permission)).assertDoesNotExist()

        assertSnapshot(
            "QrScannerScreen-permissionDenied",
            "QrScannerScreen(...): CAMERA requested and refused (launcher callback isGranted=false) " +
                "-> 'Camera Permission Denied' with 'Open Settings', 'Grant Permission' gone",
        )
    }

    @Test
    fun cameraUnavailableAfterGrant_matchesSemanticsSnapshot() {
        setCameraPermission(granted = true)
        composeRule.setContent { QrScannerScreen(
                grantedCameraPermission = cameraPermissionGranted,
                permissionRationaleRes = network.columba.app.ui.R.string.camera_permission_rationale,
                decodeQrPayload = { null },
                checkContactExists = { null },
                addContactFromQrCode = { _, _ -> true },
            ) }
        // Robolectric resolves ProcessCameraProvider but exposes no camera, so the bind fails: the
        // error card arrives from the CameraX listener, not from the first frame.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText(CAMERA_UNAVAILABLE_MESSAGE).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText(CAMERA_UNAVAILABLE_MESSAGE).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(res(R.string.qr_scanner_turn_on_flash)).assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.qr_scanner_title)).assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.qr_scanner_camera_permission_required)).assertDoesNotExist()
        composeRule.onNodeWithText(res(R.string.qr_scanner_grant_permission)).assertDoesNotExist()
        // The error card replaces the hint card; exactly one bottom card is on screen.
        composeRule.onNodeWithText(res(R.string.qr_scanner_hint)).assertDoesNotExist()

        assertSnapshot(
            "QrScannerScreen-cameraUnavailable",
            "QrScannerScreen(...): CAMERA granted, CameraX bind failed (no camera in Robolectric) " +
                "-> top bar with flash toggle + '$CAMERA_UNAVAILABLE_MESSAGE' card, no prompt",
        )
    }

    private var cameraPermissionGranted = false

    private fun setCameraPermission(granted: Boolean) {
        cameraPermissionGranted = granted
        val application = ApplicationProvider.getApplicationContext<Application>()
        if (granted) {
            shadowOf(application).grantPermissions(Manifest.permission.CAMERA)
        } else {
            shadowOf(application).denyPermissions(Manifest.permission.CAMERA)
        }
    }

    /**
     * Answers [request] with the given outcome. There is no system dialog under Robolectric, so this
     * is the only route into `rememberLauncherForActivityResult`'s callback.
     */
    private fun deliverPermissionResult(
        request: ShadowActivity.PermissionsRequest,
        granted: Boolean,
    ) {
        @Suppress("DEPRECATION")
        composeRule.activity.onRequestPermissionsResult(
            request.requestCode,
            request.requestedPermissions,
            intArrayOf(if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED),
        )
        composeRule.waitForIdle()
    }

    private fun res(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun assertSnapshot(
        name: String,
        state: String,
    ) {
        val tree = composeRule.snapshotAllWindows()
        val file = snapshotFile(name)
        val rendered = "# $state\n${tree.trimEnd()}\n"
        if (recordRequested()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered, Charsets.UTF_8)
            return
        }
        assertTrue(
            "Semantics snapshot '${file.path}' is missing. Re-run with -PrecordTexts to record it.",
            file.exists(),
        )
        val recorded = file.readText(Charsets.UTF_8)
        assertTrue(
            "Semantics snapshot '$name' is blank; it characterizes nothing.",
            recorded.isNotBlank(),
        )
        assertEquals(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional)",
            recorded.trim(),
            rendered.trim(),
        )
    }

    /**
     * The unit-test JVM starts in the `app` module directory, so the golden path is resolved by
     * walking up to the repository root (the same resolution the other semantics classes use) -
     * a bare relative path would record into `app/app/...` and then fail on CI as "missing".
     */
    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "$SNAPSHOT_DIR/$name.txt")
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    private companion object {
        const val SNAPSHOT_DIR = "ui/src/test/resources/semantics"
    }
}
