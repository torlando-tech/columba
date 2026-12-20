package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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

/**
 * Layer B (harness plan §1) for the QR-code components in `QrCodeComposables.kt`:
 * the interaction contract. [QrCodeImage] renders loading → image for real
 * data and the "No data to encode" error for blank input; a loaded image is
 * clickable and opens a full-screen expanded overlay (content description
 * "QR Code (tap to close)") that closes again on tap, while the error state's
 * image stays disabled — clicking it must never open the overlay.
 * [HashSection] renders title + hash and its Copy button fires its `onCopy` callback.
 *
 * The render-level text proof lives in `QrTextGoldenTest`; this file pins behavior.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class QrCodeComposablesTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun loadedData_displaysQrImage() {
        composeTestRule.setContent { QrCodeImage(data = QR_DATA) }
        waitForQrBitmap()

        composeTestRule.onNodeWithContentDescription(QR_CONTENT_DESCRIPTION).assertIsDisplayed()
        composeTestRule.onNodeWithText(NO_DATA_ERROR).assertDoesNotExist()
    }

    @Test
    fun blankData_showsNoDataError() {
        composeTestRule.setContent { QrCodeImage(data = "") }
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule
                .onAllNodesWithText(NO_DATA_ERROR)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        composeTestRule.onNodeWithText(NO_DATA_ERROR).assertIsDisplayed()
    }

    @Test
    fun loadedImageClick_opensExpandedOverlay() {
        composeTestRule.setContent { QrCodeImage(data = QR_DATA) }
        waitForQrBitmap()

        composeTestRule.onNodeWithContentDescription(QR_CONTENT_DESCRIPTION).performClick()

        composeTestRule.onNodeWithContentDescription(EXPANDED_CONTENT_DESCRIPTION).assertIsDisplayed()
    }

    @Test
    fun expandedOverlayClick_closesOverlay() {
        composeTestRule.setContent { QrCodeImage(data = QR_DATA) }
        waitForQrBitmap()
        composeTestRule.onNodeWithContentDescription(QR_CONTENT_DESCRIPTION).performClick()
        composeTestRule.onNodeWithContentDescription(EXPANDED_CONTENT_DESCRIPTION).assertIsDisplayed()

        composeTestRule.onNodeWithContentDescription(EXPANDED_CONTENT_DESCRIPTION).performClick()

        composeTestRule.onNodeWithContentDescription(EXPANDED_CONTENT_DESCRIPTION).assertDoesNotExist()
    }

    @Test
    fun blankDataClick_doesNotOpenExpandedOverlay() {
        // The collapsed image is clickable(enabled = qrBitmap != null); in the
        // blank-data error state there is no bitmap, so the guarded click must
        // be ignored rather than open an overlay with nothing to show.
        composeTestRule.setContent { QrCodeImage(data = "") }
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule
                .onAllNodesWithText(NO_DATA_ERROR)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        composeTestRule.onNodeWithText(NO_DATA_ERROR).performClick()

        composeTestRule.onNodeWithContentDescription(EXPANDED_CONTENT_DESCRIPTION).assertDoesNotExist()
    }

    @Test
    fun hashSection_rendersTitleAndHash() {
        composeTestRule.setContent {
            HashSection(
                title = HASH_TITLE,
                hash = PUBLIC_KEY_HASH,
                onCopy = {},
            )
        }

        composeTestRule.onNodeWithText(HASH_TITLE).assertIsDisplayed()
        composeTestRule.onNodeWithText(PUBLIC_KEY_HASH).assertIsDisplayed()
    }

    @Test
    fun hashSection_copyButtonClick_firesOnCopy() {
        var copyFired = false
        composeTestRule.setContent {
            HashSection(
                title = HASH_TITLE,
                hash = PUBLIC_KEY_HASH,
                onCopy = { copyFired = true },
            )
        }

        composeTestRule.onNodeWithContentDescription(COPY_CONTENT_DESCRIPTION).performClick()

        assertTrue(
            "Tapping the copy button must fire onCopy",
            copyFired,
        )
    }

    /**
     * The QR bitmap is generated on [kotlinx.coroutines.Dispatchers.Default],
     * outside the Compose test clock; wait for the loaded image.
     */
    private fun waitForQrBitmap() {
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule
                .onAllNodes(hasContentDescription(QR_CONTENT_DESCRIPTION), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    private companion object {
        const val QR_DATA = "columba:identity:0123456789abcdef"
        const val QR_CONTENT_DESCRIPTION = "QR Code"
        const val EXPANDED_CONTENT_DESCRIPTION = "QR Code (tap to close)"
        const val NO_DATA_ERROR = "No data to encode"
        const val HASH_TITLE = "Public Key Hash"
        const val PUBLIC_KEY_HASH = "0123456789abcdef0123456789abcdef"
        const val COPY_CONTENT_DESCRIPTION = "Copy"
    }
}
