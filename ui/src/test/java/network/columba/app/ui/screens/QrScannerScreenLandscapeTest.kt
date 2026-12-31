package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.ui.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C of the UI extraction harness for [QrScannerScreen] in the short landscape window
 * (`w640dp-h320dp`), the other condition the release checklist names.
 *
 * What this class pins is the camera branch: its chrome is edge-anchored - back arrow and flash
 * toggle in the `Scaffold` top bar, the error/hint card bottom-aligned with `navigationBarsPadding`
 * - so it survives a 320dp-tall window, and that anchoring is exactly what a `:ui` extraction could
 * silently lose by re-parenting the card into a scrolling column or dropping the `align`.
 *
 * The permission branch does **not** hold in this window and is deliberately asserted only for the
 * part that does: the heading and the back arrow. With production unmodified, `Grant Permission` -
 * the only way forward for a user who has not granted CAMERA - is measured against zero remaining
 * height here: `Rect(0.0, 0.0, 0.0, 0.0)` in a 320dp-tall window at font scale 1 and at 2 both,
 * because `PermissionRequiredContent` is a centered `Column` with a multi-line rationale and no
 * scroll container, and the `Column` hands its overflowing children zero height. Pinning that as
 * expected behavior would bless the bug, so the gap is recorded instead in
 * `.scratch/ui-extraction-harness/findings/qr-scanner-permission-action-stranded-in-short-windows.md`,
 * which also names the assertion to add back here once the scroll container lands.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1 - the rationale's measured height is what decides whether
 * the button survives.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w640dp-h320dp", sdk = [34], application = Application::class)
class QrScannerScreenLandscapeTest : QrScannerScreenReachabilityFixture() {
    @Test
    fun cameraBranchChromeStaysReachableInShortLandscape() {
        var backClicks = 0
        setCameraPermission(granted = true)
        composeRule.setContent {
            QrScannerScreen(
                onBackClick = { backClicks++ },
                grantedCameraPermission = cameraPermissionGranted,
            permissionRationaleRes = network.columba.app.ui.R.string.camera_permission_rationale,
            decodeQrPayload = { null },
            checkContactExists = { null },
            addContactFromQrCode = { _, _ -> true },
            )
        }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText(CAMERA_UNAVAILABLE_MESSAGE).fetchSemanticsNodes().isNotEmpty()
        }

        val backArrow = composeRule.onNodeWithContentDescription(res(R.string.back))
        assertReachable(backArrow, "top-bar back arrow")
        assertReachable(
            composeRule.onNodeWithContentDescription(res(R.string.qr_scanner_turn_on_flash)),
            "flash toggle",
        )
        assertContentReachable(
            composeRule.onNodeWithText(CAMERA_UNAVAILABLE_MESSAGE),
            "camera error card (bottom-anchored last content row)",
        )

        backArrow.performClick()
        assertEquals(
            "the back arrow must fire onBackClick once, and only it",
            1,
            backClicks,
        )
        composeRule.onNodeWithText(CAMERA_UNAVAILABLE_MESSAGE).assertIsDisplayed()
    }

    @Test
    fun flashToggleStaysReachableAndFlipsStateInShortLandscape() {
        setCameraPermission(granted = true)
        composeRule.setContent { QrScannerScreen(
                grantedCameraPermission = cameraPermissionGranted,
                permissionRationaleRes = network.columba.app.ui.R.string.camera_permission_rationale,
                decodeQrPayload = { null },
                checkContactExists = { null },
                addContactFromQrCode = { _, _ -> true },
            ) }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText(CAMERA_UNAVAILABLE_MESSAGE).fetchSemanticsNodes().isNotEmpty()
        }

        val flashToggle = composeRule.onNodeWithContentDescription(res(R.string.qr_scanner_turn_on_flash))
        assertReachable(flashToggle, "flash toggle")
        flashToggle.performClick()
        composeRule.onNodeWithContentDescription(res(R.string.qr_scanner_turn_off_flash)).assertIsDisplayed()
    }

    @Test
    fun permissionPromptHeadingStaysReachableInShortLandscape() {
        setCameraPermission(granted = false)
        composeRule.setContent { QrScannerScreen(
                grantedCameraPermission = cameraPermissionGranted,
                permissionRationaleRes = network.columba.app.ui.R.string.camera_permission_rationale,
                decodeQrPayload = { null },
                checkContactExists = { null },
                addContactFromQrCode = { _, _ -> true },
            ) }
        composeRule.waitForIdle()

        assertReachable(composeRule.onNodeWithContentDescription(res(R.string.back)), "top-bar back arrow")
        assertContentReachable(
            composeRule.onNodeWithText(res(R.string.qr_scanner_camera_permission_required)),
            "permission heading",
        )
    }
}
