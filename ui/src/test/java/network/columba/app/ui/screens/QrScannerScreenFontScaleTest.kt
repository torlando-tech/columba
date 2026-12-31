package network.columba.app.ui.screens

import android.app.Application
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.WithFontScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C of the UI extraction harness for [QrScannerScreen] (issue 093): the screen rendered at
 * font scale 2 on a modern-phone window (`w411dp-h891dp`), which is the condition the release
 * checklist names, plus the proof that the reachable primary action is still the wired one.
 *
 * A phone-shaped device qualifier rather than the harness frame: the screen has no scroll container
 * at all, so what matters is whether its own content fits the window a user holds, and the frame
 * helper exists to shorten a viewport that is otherwise too tall. At 2x font (effective ~1.7x,
 * see `ComposeUiHarness.WithFontScale`) the permission prompt's long multi-line rationale plus the
 * `Grant Permission` button fit that window, which is exactly what the first test below asserts -
 * with a measured height, not merely presence in the tree. They do **not** fit a short landscape
 * window; that gap is measured and recorded in
 * `.scratch/ui-extraction-harness/findings/qr-scanner-permission-action-stranded-in-short-windows.md`.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1: without it `Paint.measureText` is stubbed and the text
 * that decides whether this content overflows is unmeasurable.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp", sdk = [34], application = Application::class)
class QrScannerScreenFontScaleTest : QrScannerScreenReachabilityFixture() {
    @Test
    fun permissionPromptActionsStayReachableAndStayWiredAtDoubleFontScale() {
        var backClicks = 0
        setCameraPermission(granted = false)
        composeRule.setContent {
            WithFontScale(2f) {
                QrScannerScreen(
                    onBackClick = { backClicks++ },
                    grantedCameraPermission = cameraPermissionGranted,
                permissionRationaleRes = network.columba.app.ui.R.string.camera_permission_rationale,
                decodeQrPayload = { null },
                checkContactExists = { null },
                addContactFromQrCode = { _, _ -> true },
                )
            }
        }
        composeRule.waitForIdle()

        assertReachable(composeRule.onNodeWithContentDescription(res(R.string.back)), "top-bar back arrow")
        assertContentReachable(
            composeRule.onNodeWithText(res(R.string.qr_scanner_camera_permission_required)),
            "permission heading",
        )
        assertContentReachable(
            composeRule.onNodeWithText(res(R.string.camera_permission_rationale)),
            "permission rationale",
        )
        val grantButton = composeRule.onNodeWithText(res(R.string.qr_scanner_grant_permission))
        assertReachable(grantButton, "Grant Permission button (last content row)")

        // Reaching the only way forward is worth nothing unless the control still does its job: press
        // it and require a CAMERA request of its own - not the Settings detour the denied state uses,
        // not the back navigation the top bar owns, and not the request the screen already launched
        // during composition (see QrScannerPermissionRequests for why identity is the discriminator).
        val pendingBeforePress = QrScannerPermissionRequests.latest(composeRule.activity)
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).clearNextStartedActivities()
        grantButton.performClick()
        composeRule.waitForIdle()
        assertNull(
            "Grant Permission started an activity; it must request the CAMERA permission instead.",
            shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity,
        )
        val requested =
            QrScannerPermissionRequests.requireIssuedByPress(
                composeRule.activity,
                pendingBeforePress,
                "Grant Permission",
            )

        // The request result is what advances the screen: granting leaves the prompt behind.
        @Suppress("DEPRECATION")
        composeRule.activity.onRequestPermissionsResult(
            requested.requestCode,
            requested.requestedPermissions,
            intArrayOf(PackageManager.PERMISSION_GRANTED),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText(res(R.string.qr_scanner_grant_permission)).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(res(R.string.qr_scanner_turn_on_flash)).assertIsDisplayed()
        assertEquals("no reachability press may fire onBackClick", 0, backClicks)
    }

    @Test
    fun cameraBranchActionsStayReachableAtDoubleFontScale() {
        var backClicks = 0
        setCameraPermission(granted = true)
        composeRule.setContent {
            WithFontScale(2f) {
                QrScannerScreen(
                    onBackClick = { backClicks++ },
                    grantedCameraPermission = cameraPermissionGranted,
                permissionRationaleRes = network.columba.app.ui.R.string.camera_permission_rationale,
                decodeQrPayload = { null },
                checkContactExists = { null },
                addContactFromQrCode = { _, _ -> true },
                )
            }
        }
        // Robolectric resolves ProcessCameraProvider but exposes no camera, so the bind fails and
        // the screen lands on its error card - the COLUMBA-BA state, deterministically.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText(CAMERA_UNAVAILABLE_MESSAGE).fetchSemanticsNodes().isNotEmpty()
        }

        assertReachable(composeRule.onNodeWithContentDescription(res(R.string.back)), "top-bar back arrow")
        assertReachable(
            composeRule.onNodeWithContentDescription(res(R.string.qr_scanner_turn_on_flash)),
            "flash toggle",
        )
        assertContentReachable(
            composeRule.onNodeWithText(CAMERA_UNAVAILABLE_MESSAGE),
            "camera error card (bottom-anchored last content row)",
        )

        composeRule.onNodeWithContentDescription(res(R.string.qr_scanner_turn_on_flash)).performClick()
        composeRule.onNodeWithContentDescription(res(R.string.qr_scanner_turn_off_flash)).assertIsDisplayed()
        assertEquals("no reachability press may fire onBackClick", 0, backClicks)
    }
}
