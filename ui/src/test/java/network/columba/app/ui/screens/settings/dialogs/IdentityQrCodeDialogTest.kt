package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import network.columba.app.ui.R
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (harness plan §1) for [IdentityQrCodeDialog]: state in → UI out, and every callback the
 * seam exposes (`IdentityQrCodeDialog.kt:24-31`), plus the two copy actions the wrapper wires to
 * `LocalClipboardManager` itself.
 *
 * Nothing is faked about the component: the dialog under test is the production composable, and its
 * only ambient dependency — the clipboard — is exercised for real through the host activity's
 * framework `ClipboardManager`, the way `MyIdentityScreenTest.kt:278-282` reads it. The two dialog
 * callbacks are recording lambdas rather than mocks, so a callback that fires twice, or the wrong
 * one firing, shows up as a wrong count instead of a stubbing detail.
 *
 * The claims are the ones the wrapper owns and the component-level tests
 * (`ui/components/IdentityQrCodeDialogContentSemanticsTest.kt`, `QrTextGoldenTest.kt`) cannot make:
 * that `onShareClick` sits on the Share button in the slot rather than on the Close action, that
 * each of the two `HashSection`s copies *its own* hash (both copy buttons publish the same "Copy"
 * label, so only the value that reaches the clipboard tells them apart), and which part of the slot
 * each nullable parameter removes.
 *
 * The QR image is pinned as a loaded image for the fixed payload, not as pixels: the bitmap is
 * generated on `Dispatchers.Default` (`QrCodeComposables.kt:96-113`), so what is observable at this
 * seam is that the image node exists and neither of the encoder's two failure strings does — that
 * is what "the payload the caller handed the dialog reached the encoder" looks like in semantics.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    // The dialog's body is taller than Robolectric's default 320x470dp screen, and a `performClick()`
    // on a control the viewport has pushed out synthesizes a tap outside the window and silently does
    // nothing — which would read here as "the callback never fired". The phone shape this dialog is
    // opened on, and the one the layer-C runners certify, is the condition these interactions are
    // recorded under; [scrolledIntoView] keeps them working if the body ever outgrows it.
    qualifiers = "w411dp-h891dp-xhdpi",
)
class IdentityQrCodeDialogTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var dismissCalls = 0
    private var shareCalls = 0

    /**
     * The dialog's share action is the slot's full-width button, and firing it must not be confused
     * with dismissal: the callers keep the dialog open behind the share sheet (`ChatsScreen.kt:689`
     * starts an `ACTION_SEND` chooser and leaves `showQrCodeDialog` set).
     */
    @Test
    fun shareButtonClick_firesOnShareClickOnceAndNotOnDismiss() {
        renderDialog(identityHash = IDENTITY_HASH, destinationHash = DESTINATION_HASH, qrCodeData = QR_PAYLOAD)

        composeRule
            .onNode(hasClickAction() and hasText(shareLabel(), substring = false))
            .scrolledIntoView()
            .performClick()
        composeRule.waitForIdle()

        assertEquals("onShareClick call count", 1, shareCalls)
        assertEquals("the share action must not also dismiss the dialog", 0, dismissCalls)
    }

    /**
     * The app bar's Close action is the dialog's only route to dismissal
     * (`IdentityQrCodeDialogContent.kt:88`), so the wrapper's `onDismiss` has to arrive through it.
     */
    @Test
    fun closeActionClick_firesOnDismissOnceAndNotOnShareClick() {
        renderDialog(identityHash = IDENTITY_HASH, destinationHash = DESTINATION_HASH, qrCodeData = QR_PAYLOAD)

        composeRule.onNodeWithContentDescription(closeLabel(), substring = false).performClick()
        composeRule.waitForIdle()

        assertEquals("onDismiss call count", 1, dismissCalls)
        assertEquals("dismissing must not start a share", 0, shareCalls)
    }

    /**
     * The two copy buttons carry the same published label, so this pins the wrapper's
     * `onCopy = { clipboardManager.setText(AnnotatedString(identityHash)) }`
     * (`IdentityQrCodeDialog.kt:60`) to the identity value specifically — and to nothing else: the
     * clipboard holds exactly the identity hash, not the destination hash the section below it shows.
     */
    @Test
    fun identityCopyActionClick_copiesTheIdentityHashExactly() {
        renderDialog(identityHash = IDENTITY_HASH, destinationHash = DESTINATION_HASH, qrCodeData = QR_PAYLOAD)
        assertHashesRenderedInOrder()

        copyActions()[0].scrolledIntoView().performClick()
        composeRule.waitForIdle()

        assertEquals(
            "the first copy action must put the identity hash on the clipboard verbatim",
            IDENTITY_HASH,
            clipboardText(),
        )
        assertEquals("copying must not share or dismiss", 0, shareCalls + dismissCalls)
    }

    /**
     * The second copy action copies the destination hash, which is what separates the two identical
     * buttons: paired with [identityCopyActionClick_copiesTheIdentityHashExactly] the two
     * `HashSection`s cannot have been handed each other's value.
     */
    @Test
    fun destinationCopyActionClick_copiesTheDestinationHashExactly() {
        renderDialog(identityHash = IDENTITY_HASH, destinationHash = DESTINATION_HASH, qrCodeData = QR_PAYLOAD)
        assertHashesRenderedInOrder()

        copyActions()[1].scrolledIntoView().performClick()
        composeRule.waitForIdle()

        val copied = clipboardText()
        assertEquals(
            "the second copy action must put the destination hash on the clipboard verbatim",
            DESTINATION_HASH,
            copied,
        )
        assertNotEquals("copying the destination must not leak the identity hash", IDENTITY_HASH, copied)
    }

    /**
     * `identityHash = null` removes the whole identity section (`IdentityQrCodeDialog.kt:56`): its
     * title, its hash text and its copy action go together, and the single copy action left belongs
     * to the destination section.
     */
    @Test
    fun nullIdentityHash_omitsIdentitySectionAndLeavesDestinationCopyWorking() {
        renderDialog(identityHash = null, destinationHash = DESTINATION_HASH, qrCodeData = QR_PAYLOAD)

        composeRule.onNodeWithText(resText(R.string.identity_hash), substring = false).assertDoesNotExist()
        composeRule.onNodeWithText(IDENTITY_HASH, substring = false).assertDoesNotExist()
        composeRule
            .onNodeWithText(DESTINATION_HASH, substring = false)
            .scrolledIntoView()
            .assertIsDisplayed()
        assertEquals("one hash section means one copy action", 1, copyActionCount())

        copyActions()[0].scrolledIntoView().performClick()
        composeRule.waitForIdle()

        assertEquals("the surviving copy action is the destination's", DESTINATION_HASH, clipboardText())
    }

    /**
     * The mirror arm (`IdentityQrCodeDialog.kt:65`): `destinationHash = null` leaves the identity
     * section whole, so the surviving copy action must still hand out the *identity* hash.
     */
    @Test
    fun nullDestinationHash_omitsDestinationSectionAndIdentityCopyStillCopiesIdentityHash() {
        renderDialog(identityHash = IDENTITY_HASH, destinationHash = null, qrCodeData = QR_PAYLOAD)

        composeRule.onNodeWithText(resText(R.string.identity_destination_hash_lxmf), substring = false).assertDoesNotExist()
        composeRule.onNodeWithText(DESTINATION_HASH, substring = false).assertDoesNotExist()
        assertEquals("one hash section means one copy action", 1, copyActionCount())

        copyActions()[0].scrolledIntoView().performClick()
        composeRule.waitForIdle()

        assertEquals(IDENTITY_HASH, clipboardText())
    }

    /**
     * `qrCodeData = null` reaches the guarded image branch of the component
     * (`IdentityQrCodeDialogContent.kt:123`) through the wrapper's forwarding parameter: image and
     * scan hint disappear as a pair while Share and both hash sections with both copy actions stay.
     */
    @Test
    fun nullQrCodeData_omitsQrImageAndScanHintButKeepsShareAndBothCopyActions() {
        renderDialog(identityHash = IDENTITY_HASH, destinationHash = DESTINATION_HASH, qrCodeData = null)

        composeRule.onNodeWithContentDescription(qrLabel(), substring = false).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.identity_qr_scan_hint), substring = false).assertDoesNotExist()
        composeRule
            .onNode(hasClickAction() and hasText(shareLabel(), substring = false))
            .scrolledIntoView()
            .assertIsDisplayed()
        assertEquals(2, copyActionCount())

        copyActions()[1].scrolledIntoView().performClick()
        composeRule.waitForIdle()

        assertEquals("the slot still copies without a QR code", DESTINATION_HASH, clipboardText())
    }

    /**
     * The set side of the same parameter: with a payload the dialog shows a loaded QR image and the
     * scan hint, and neither of `QrCodeImage`'s failure strings ("No data to encode", "Failed to
     * generate QR code") appears. With
     * [nullQrCodeData_omitsQrImageAndScanHintButKeepsShareAndBothCopyActions] this pins `qrCodeData`
     * forwarding in both directions, and it is the deterministic-QR claim of this issue: the fixed
     * [QR_PAYLOAD] either encodes or the error text shows, so a payload that stopped reaching the
     * encoder cannot pass silently.
     */
    @Test
    fun qrCodeDataSet_rendersTheLoadedQrImageAndNoEncoderError() {
        renderDialog(identityHash = IDENTITY_HASH, destinationHash = DESTINATION_HASH, qrCodeData = QR_PAYLOAD)

        composeRule
            .onNodeWithContentDescription(qrLabel(), substring = false)
            .scrolledIntoView()
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.identity_qr_scan_hint), substring = false)
            .scrolledIntoView()
            .assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.qr_composables_no_data), substring = false).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.qr_composables_generate_failed), substring = false).assertDoesNotExist()
    }

    /**
     * `displayName` is the parameter that reaches the body verbatim, and the app-bar title is the
     * component default (`IdentityQrCodeDialogContent.kt:52`) that no caller overrides — pinned so a
     * dropped argument or a changed default reddens here instead of naming the wrong person on a
     * screen whose whole purpose is being scanned by somebody else.
     */
    @Test
    fun displayNameAndDefaultTitle_renderInAppBarAndBody() {
        renderDialog(identityHash = IDENTITY_HASH, destinationHash = DESTINATION_HASH, qrCodeData = QR_PAYLOAD)

        composeRule.onNodeWithText(resText(R.string.identity_qr_title), substring = false).assertIsDisplayed()
        composeRule.onNodeWithText(DISPLAY_NAME, substring = false).scrolledIntoView().assertIsDisplayed()
    }

    /**
     * The copy buttons are located by tree position, which is only sound while the identity section
     * really renders above the destination one — the claim that makes
     * [identityCopyActionClick_copiesTheIdentityHashExactly] and
     * [destinationCopyActionClick_copiesTheDestinationHashExactly] mean what they say.
     */
    private fun assertHashesRenderedInOrder() {
        val identityTop = composeRule.onNodeWithText(IDENTITY_HASH, substring = false).getUnclippedBoundsInRoot().top
        val destinationTop =
            composeRule.onNodeWithText(DESTINATION_HASH, substring = false).getUnclippedBoundsInRoot().top
        assertTrue(
            "the identity hash ($identityTop) must render above the destination hash ($destinationTop), " +
                "or the index-based copy selection below measures the wrong button",
            identityTop < destinationTop,
        )
    }

    private fun copyActions() =
        composeRule.onAllNodes(hasContentDescription(copyLabel(), substring = false) and hasClickAction())

    private fun copyActionCount(): Int = copyActions().fetchSemanticsNodes().size

    /**
     * Bring this node into the visible region of the dialog body before the assertion or gesture that
     * follows: everything below the app bar lives behind one `verticalScroll`, and a `performClick()`
     * aimed at a node the viewport has pushed out taps a point outside the window — it changes nothing,
     * which in this file would surface as a callback that never fired rather than as a rig failure.
     */
    private fun SemanticsNodeInteraction.scrolledIntoView(): SemanticsNodeInteraction {
        performScrollTo()
        composeRule.waitForIdle()
        return this
    }

    private fun clipboardText(): String? =
        (composeRule.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .primaryClip
            ?.getItemAt(0)
            ?.text
            ?.toString()

    private fun renderDialog(
        identityHash: String?,
        destinationHash: String?,
        qrCodeData: String?,
    ) {
        composeRule.setContent {
            ColumbaTheme {
                IdentityQrCodeDialog(
                    displayName = DISPLAY_NAME,
                    identityHash = identityHash,
                    destinationHash = destinationHash,
                    qrCodeData = qrCodeData,
                    onDismiss = { dismissCalls++ },
                    onShareClick = { shareCalls++ },
                )
            }
        }
        if (qrCodeData != null) {
            waitForQrBitmap()
        } else {
            composeRule.waitForIdle()
        }
    }

    /** The QR bitmap is generated off the Compose test clock, so wait for the loaded image node. */
    private fun waitForQrBitmap() {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule
                .onAllNodes(hasContentDescription(qrLabel(), substring = false), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    private fun shareLabel(): String = resText(R.string.identity_share_identity)

    private fun closeLabel(): String = resText(R.string.identity_qr_close)

    private fun copyLabel(): String = resText(R.string.qr_composables_copy)

    private fun qrLabel(): String = resText(R.string.qr_composables_qr_code)

    private fun resText(id: Int): String = composeRule.activity.getString(id)

    private companion object {
        const val DISPLAY_NAME = "Alice"
        const val IDENTITY_HASH = "7f3a9c11d0e4b28a5c6d7e8f90123456"
        const val DESTINATION_HASH = "lxa5demo0lxdst0000000000000000000000000000"
        const val QR_PAYLOAD = "columba:identity:7f3a9c11d0e4b28a5c6d7e8f90123456"
    }
}
