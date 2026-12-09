package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * Layer B (harness plan §1) for [QrCodeBottomSheet]: the interaction contract.
 * Each option must fire [QrCodeBottomSheet.onDismiss] *before* its navigation
 * callback (the sheet closes, then the caller opens the scanner or the QR
 * view — the recorded order pins that sequencing), the sheet's own dismiss
 * request (back press) fires only `onDismiss`, and the default state renders
 * title and both option rows.
 *
 * The render-level text proof lives in `QrTextGoldenTest`; this file pins
 * behavior.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class QrCodeBottomSheetTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun rendersTitleAndBothOptions() {
        renderSheet(onDismiss = {}, onScanQrCode = {}, onShowQrCode = {})

        composeTestRule.onNodeWithText(TITLE).assertIsDisplayed()
        composeTestRule.onNodeWithText(SCAN_TITLE).assertIsDisplayed()
        composeTestRule.onNodeWithText(SCAN_SUPPORTING).assertIsDisplayed()
        composeTestRule.onNodeWithText(SHOW_TITLE).assertIsDisplayed()
        composeTestRule.onNodeWithText(SHOW_SUPPORTING).assertIsDisplayed()
    }

    @Test
    fun scanOptionClick_firesOnDismissThenOnScanQrCode() {
        val events = mutableListOf<String>()
        renderSheet(
            onDismiss = { events += "dismiss" },
            onScanQrCode = { events += "scan" },
            onShowQrCode = { events += "show" },
        )

        composeTestRule.onNodeWithText(SCAN_TITLE).performClick()

        assertEquals(
            "Scan option must dismiss the sheet first, then fire onScanQrCode, in that order",
            listOf("dismiss", "scan"),
            events,
        )
    }

    @Test
    fun showOptionClick_firesOnDismissThenOnShowQrCode() {
        val events = mutableListOf<String>()
        renderSheet(
            onDismiss = { events += "dismiss" },
            onScanQrCode = { events += "scan" },
            onShowQrCode = { events += "show" },
        )

        composeTestRule.onNodeWithText(SHOW_TITLE).performClick()

        assertEquals(
            "Show option must dismiss the sheet first, then fire onShowQrCode, in that order",
            listOf("dismiss", "show"),
            events,
        )
    }

    @Test
    fun sheetBackPress_firesOnDismissOnly() {
        val events = mutableListOf<String>()
        renderSheet(
            onDismiss = { events += "dismiss" },
            onScanQrCode = { events += "scan" },
            onShowQrCode = { events += "show" },
        )

        // The sheet's own dismiss request (back / scrim tap) is a path to
        // onDismiss that must not navigate anywhere, so drive the dialog
        // window directly rather than an option row.
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue("Expected a bottom-sheet dialog window to dismiss", dialog != null)
        dialog!!.onBackPressed()
        composeTestRule.waitForIdle()

        assertEquals(
            "Dismissing the sheet must invoke only onDismiss",
            listOf("dismiss"),
            events,
        )
    }

    private fun renderSheet(
        onDismiss: () -> Unit,
        onScanQrCode: () -> Unit,
        onShowQrCode: () -> Unit,
    ) {
        composeTestRule.setContent {
            QrCodeBottomSheet(
                onDismiss = onDismiss,
                onScanQrCode = onScanQrCode,
                onShowQrCode = onShowQrCode,
            )
        }
        composeTestRule.waitForIdle()
    }

    private companion object {
        const val TITLE = "QR Code"
        const val SCAN_TITLE = "Scan QR Code"
        const val SCAN_SUPPORTING = "Scan a contact's QR code"
        const val SHOW_TITLE = "Show QR Code"
        const val SHOW_SUPPORTING = "Show your QR code for others to scan"
    }
}
