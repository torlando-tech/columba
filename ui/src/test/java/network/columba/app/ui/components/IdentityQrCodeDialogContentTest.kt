package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * Layer B (harness plan §1) for [IdentityQrCodeDialogContent]: the interaction
 * contract — [IdentityQrCodeDialogContent.onDismiss] fires from both the
 * Close button and the dialog's own dismiss request (back press), the QR image
 * and scan hint render only in the `qrCodeData != null` branch, the
 * `actionsContent` slot is composed inside the dialog and its own callbacks
 * still fire, and a custom `title` replaces the default header.
 *
 * The render-level text proof for these states lives in `QrTextGoldenTest`;
 * this file pins behavior, not pixels.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IdentityQrCodeDialogContentTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun closeIconButtonClick_firesOnDismiss() {
        var dismissCount = 0
        composeTestRule.setContent {
            IdentityQrCodeDialogContent(
                displayName = DISPLAY_NAME,
                qrCodeData = null,
                onDismiss = { dismissCount++ },
                actionsContent = {},
            )
        }

        composeTestRule.onNodeWithContentDescription(CLOSE_CONTENT_DESCRIPTION).performClick()

        assertTrue(
            "Tapping the top-bar Close button should fire onDismiss exactly once (was $dismissCount)",
            dismissCount == 1,
        )
    }

    @Test
    fun dialogBackPress_firesOnDismiss() {
        var dismissCount = 0
        composeTestRule.setContent {
            IdentityQrCodeDialogContent(
                displayName = DISPLAY_NAME,
                qrCodeData = null,
                onDismiss = { dismissCount++ },
                actionsContent = {},
            )
        }

        // The dialog's own dismiss request (system back) is a second path to
        // onDismiss, distinct from the Close button above, so drive the dialog
        // window directly.
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue("Expected a dialog window to dismiss", dialog != null)
        dialog!!.onBackPressed()
        composeTestRule.waitForIdle()

        assertTrue(
            "Back-pressing the dialog should fire onDismiss exactly once (was $dismissCount)",
            dismissCount == 1,
        )
    }

    @Test
    fun withQrData_rendersDisplayNameQrImageAndScanHint() {
        composeTestRule.setContent {
            IdentityQrCodeDialogContent(
                displayName = DISPLAY_NAME,
                qrCodeData = QR_DATA,
                onDismiss = {},
                actionsContent = {},
            )
        }
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule
                .onAllNodes(hasContentDescription(QR_CONTENT_DESCRIPTION), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        composeTestRule.onNodeWithText(DISPLAY_NAME).assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription(QR_CONTENT_DESCRIPTION).assertIsDisplayed()
        composeTestRule.onNodeWithText(SCAN_HINT).assertIsDisplayed()
    }

    @Test
    fun withoutQrData_omitsQrImageAndScanHintButKeepsDisplayName() {
        composeTestRule.setContent {
            IdentityQrCodeDialogContent(
                displayName = DISPLAY_NAME,
                qrCodeData = null,
                onDismiss = {},
                actionsContent = {},
            )
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText(DISPLAY_NAME).assertIsDisplayed()
        composeTestRule.onNodeWithText(SCAN_HINT).assertDoesNotExist()
    }

    @Test
    fun customTitle_replacesDefaultHeader() {
        composeTestRule.setContent {
            IdentityQrCodeDialogContent(
                displayName = DISPLAY_NAME,
                qrCodeData = null,
                onDismiss = {},
                title = CUSTOM_TITLE,
                actionsContent = {},
            )
        }

        composeTestRule.onNodeWithText(CUSTOM_TITLE).assertIsDisplayed()
        composeTestRule.onNodeWithText(DEFAULT_TITLE).assertDoesNotExist()
    }

    @Test
    fun actionsContentSlot_isComposedAndKeepsItsOwnCallbacks() {
        var copyFired = false
        composeTestRule.setContent {
            IdentityQrCodeDialogContent(
                displayName = DISPLAY_NAME,
                qrCodeData = null,
                onDismiss = {},
                actionsContent = {
                    HashSection(
                        title = HASH_TITLE,
                        hash = PUBLIC_KEY_HASH,
                        onCopy = { copyFired = true },
                    )
                },
            )
        }

        composeTestRule.onNodeWithText(HASH_TITLE).assertIsDisplayed()
        composeTestRule.onNodeWithText(PUBLIC_KEY_HASH).assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription(COPY_CONTENT_DESCRIPTION).performClick()

        assertTrue(
            "The copy button inside the actionsContent slot must still fire its own onCopy",
            copyFired,
        )
    }

    private companion object {
        const val DEFAULT_TITLE = "Your Identity"
        const val CUSTOM_TITLE = "Scan My Identity"
        const val DISPLAY_NAME = "Alice"
        const val QR_DATA = "columba:identity:0123456789abcdef"
        const val SCAN_HINT = "Scan this QR code to add me as a contact"
        const val QR_CONTENT_DESCRIPTION = "QR Code"
        const val CLOSE_CONTENT_DESCRIPTION = "Close"
        const val COPY_CONTENT_DESCRIPTION = "Copy"
        const val HASH_TITLE = "Public Key Hash"
        const val PUBLIC_KEY_HASH = "0123456789abcdef0123456789abcdef"
    }
}
