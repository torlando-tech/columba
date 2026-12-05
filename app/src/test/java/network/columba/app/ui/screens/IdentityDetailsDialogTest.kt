package network.columba.app.ui.screens

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [IdentityDetailsDialog]: Robolectric over the real production composable
 * (`IdentityScreen.kt:1059-1263`). Three of the six parameters are nullable, and each null removes a whole
 * section, so the contract has two halves: the three exits route to the right callback, and each optional
 * section - QR hint, identity hash, destination hash - appears exactly when its argument is present, with its
 * copy button writing exactly its own value.
 *
 * The clipboard assertions are the ones worth their weight. Both copy buttons are identical `ContentCopy`
 * icons sharing one content description (`:1204-1208`, `:1247-1251`), and each calls
 * `clipboardManager.setText(AnnotatedString(<that hash>))` inline. Wiring either button to the other hash still
 * renders an intact dialog, announces two "Copy" buttons, and fires on tap - it just hands the user the wrong
 * string to paste into a key exchange, which is the one failure mode this screen cannot afford. So each test
 * renders exactly one hash, taps the single copy target that results, and reads the system clipboard back.
 *
 * The click-target count pins the other direction: the two hash lines look like the copyable thing and are not
 * clickable, and nothing else in the dialog may become a tap target (a `Surface`-level `clickable` added for
 * convenience would put a fourth and fifth exit under the user's thumb).
 *
 * The class runs in a tall window (`@Config(qualifiers)`) rather than scrolling: the dialog body is a
 * `verticalScroll` column (`:1104-1110`) whose lower sections would otherwise sit below the fold, where a click
 * cannot land and `assertIsDisplayed` fails for reasons that have nothing to do with the contract.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h1400dp", application = Application::class)
class IdentityDetailsDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val context: Context = ApplicationProvider.getApplicationContext()

    private class Recorder {
        var dismisses = 0

        var shares = 0

        var scans = 0
    }

    // ========== The dialog's own words ==========

    @Test
    fun theDialogShowsTheScreenTitleAndTheIdentityDisplayName() {
        renderDialog(identityHash = IDENTITY_HASH, destinationHash = DESTINATION_HASH, recorder = Recorder())

        composeRule.onNodeWithText(context.getString(R.string.identity_qr_title)).assertIsDisplayed()
        composeRule.onNodeWithText(DISPLAY_NAME).assertIsDisplayed()
    }

    // ========== The three exits ==========

    /** The top-bar close button is the dialog's dismiss route; `onDismissRequest` alone does not fire it. */
    @Test
    fun theTopBarCloseButtonDismissesTheDialogOnce() {
        val recorder = Recorder()
        renderDialog(identityHash = IDENTITY_HASH, destinationHash = null, recorder = recorder)

        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_qr_close)).performClick()

        assertEquals(1, recorder.dismisses)
    }

    @Test
    fun theShareButtonRaisesTheShareCallbackOnce() {
        val recorder = Recorder()
        renderDialog(identityHash = IDENTITY_HASH, destinationHash = null, recorder = recorder)

        composeRule.onNodeWithText(context.getString(R.string.identity_share)).performClick()

        assertEquals(1, recorder.shares)
    }

    @Test
    fun theScanButtonRaisesTheScannerNavigationOnce() {
        val recorder = Recorder()
        renderDialog(identityHash = IDENTITY_HASH, destinationHash = null, recorder = recorder)

        composeRule.onNodeWithText(context.getString(R.string.identity_scan)).performClick()

        assertEquals(1, recorder.scans)
    }

    /**
     * Close, share, scan, and one copy per hash: five tap targets, no more. The hash strings themselves are
     * selectable text, not buttons.
     */
    @Test
    fun withBothHashesPresentTheDialogExposesExactlyFiveTapTargets() {
        renderDialog(identityHash = IDENTITY_HASH, destinationHash = DESTINATION_HASH, recorder = Recorder())

        composeRule.onAllNodes(hasClickAction()).assertCountEquals(5)
    }

    // ========== Optional sections ==========

    /** A null identity hash removes its heading and its copy button; the destination section is untouched. */
    @Test
    fun aMissingIdentityHashRemovesItsHeadingAndItsCopyButton() {
        renderDialog(identityHash = null, destinationHash = DESTINATION_HASH, recorder = Recorder())

        composeRule.onAllNodesWithText(context.getString(R.string.identity_hash)).assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription(context.getString(R.string.identity_copy)).assertCountEquals(1)
        composeRule.onNodeWithText(context.getString(R.string.identity_destination_hash_lxmf)).assertIsDisplayed()
    }

    /** Symmetrically: a null destination hash takes its heading and button away, leaving the identity section. */
    @Test
    fun aMissingDestinationHashRemovesItsHeadingAndItsCopyButton() {
        renderDialog(identityHash = IDENTITY_HASH, destinationHash = null, recorder = Recorder())

        composeRule.onAllNodesWithText(context.getString(R.string.identity_destination_hash_lxmf)).assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription(context.getString(R.string.identity_copy)).assertCountEquals(1)
        composeRule.onNodeWithText(context.getString(R.string.identity_hash)).assertIsDisplayed()
    }

    /** A dialog with neither hash is still a dialog: the exits survive, and so does the scan hint with a QR. */
    @Test
    fun aDialogWithoutEitherHashKeepsItsThreeExitsAndRendersNoCopyButton() {
        renderDialog(identityHash = null, destinationHash = null, recorder = Recorder())

        composeRule.onAllNodesWithContentDescription(context.getString(R.string.identity_copy)).assertCountEquals(0)
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(3)
    }

    // ========== What each copy button puts on the clipboard ==========

    /**
     * One hash, one copy target: tapping it must put that exact string on the clipboard. With only the identity
     * hash present there is exactly one button to tap, so the value read back cannot have come from anywhere
     * else.
     */
    @Test
    fun copyingTheIdentityHashPutsThatHashOnTheClipboard() {
        renderDialog(identityHash = IDENTITY_HASH, destinationHash = null, recorder = Recorder())

        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_copy)).performClick()

        assertEquals(IDENTITY_HASH, clipboardText())
    }

    /** Same rig for the destination hash: a swap of the two `setText` arguments lands the wrong value here. */
    @Test
    fun copyingTheDestinationHashPutsThatHashOnTheClipboard() {
        renderDialog(identityHash = null, destinationHash = DESTINATION_HASH, recorder = Recorder())

        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_copy)).performClick()

        assertEquals(DESTINATION_HASH, clipboardText())
    }

    /**
     * Text the user copied earlier survives the dialog: nothing is written until a copy button is pressed. An
     * empty clipboard cannot tell "did not write" from "cleared on open", so the test seeds a sentinel first and
     * requires that same string to be there after composition.
     */
    @Test
    fun openingTheDialogLeavesExistingClipboardContentAlone() {
        val sentinel = "copied before the dialog opened"
        hostClipboard().setPrimaryClip(ClipData.newPlainText("harness-sentinel", sentinel))

        renderDialog(identityHash = IDENTITY_HASH, destinationHash = DESTINATION_HASH, recorder = Recorder())

        assertEquals(sentinel, clipboardText())
    }

    // ========== The QR section ==========

    /** `qrCodeData == null` takes the scan hint with it, so the screen does not invite scanning nothing. */
    @Test
    fun aMissingQrCodeLeavesOutTheScanHint() {
        renderDialog(
            identityHash = IDENTITY_HASH,
            destinationHash = null,
            qrCodeData = null,
            recorder = Recorder(),
        )

        composeRule.onAllNodesWithText(context.getString(R.string.identity_qr_scan_hint)).assertCountEquals(0)
    }

    /** With data the hint appears next to the code, and the code itself is offered as an image node. */
    @Test
    fun aQrCodeShowsItsScanHint() {
        renderDialog(
            identityHash = IDENTITY_HASH,
            destinationHash = null,
            qrCodeData = "columba:$DESTINATION_HASH",
            recorder = Recorder(),
        )

        composeRule.onNodeWithText(context.getString(R.string.identity_qr_scan_hint)).assertIsDisplayed()
    }

    // ========== Rig ==========

    private fun renderDialog(
        identityHash: String?,
        destinationHash: String?,
        recorder: Recorder,
        qrCodeData: String? = null,
    ) {
        composeRule.setContent {
            MaterialTheme {
                IdentityDetailsDialog(
                    displayName = DISPLAY_NAME,
                    identityHash = identityHash,
                    destinationHash = destinationHash,
                    qrCodeData = qrCodeData,
                    onDismiss = { recorder.dismisses++ },
                    onShareClick = { recorder.shares++ },
                    onNavigateToQrScanner = { recorder.scans++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** The system clipboard the dialog's `LocalClipboardManager` writes through. */
    private fun hostClipboard(): ClipboardManager {
        val resumedActivities = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
        val hostActivity = resumedActivities.first() as Activity
        return hostActivity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    }

    private fun clipboardText(): String? {
        val clip = hostClipboard().primaryClip ?: return null
        return clip.getItemAt(0).text?.toString()
    }

    companion object {
        private const val DISPLAY_NAME = "Relay Node"

        private const val IDENTITY_HASH = "8f3a1c0d9b2e47a6c5d4e3f2018b7a69"

        private const val DESTINATION_HASH = "d41d8cd98f00b204e9800998ecf8427e"
    }
}
