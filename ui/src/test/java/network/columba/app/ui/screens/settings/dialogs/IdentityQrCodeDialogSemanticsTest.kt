package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A (harness plan §1) for [IdentityQrCodeDialog] — the whole seam of the
 * settings/onboarding QR dialog: `displayName`, the two nullable hash parameters, the nullable
 * `qrCodeData` and the two callbacks (`IdentityQrCodeDialog.kt:24-31`).
 *
 * Plan §8 triage first: the wrapper reads no `hiltViewModel()`, no `LocalCapabilities` and no
 * navigation host — every input is a parameter, every effect a callback, and the only ambient
 * read is `LocalClipboardManager`, which is used on click and never during composition
 * (`IdentityQrCodeDialog.kt:32`). So every golden here is produced by pinning parameters alone.
 *
 * The dialog's own full-screen frame (`IdentityQrCodeDialogContent`, with its app bar, display
 * name, QR image and scan hint) is already characterized by
 * `ui/components/IdentityQrCodeDialogContentSemanticsTest.kt` (issue 018). What these goldens
 * add is the part only the wrapper owns: the `actionsContent` slot it passes down — the Share
 * button, the divider, and the two `HashSection`s with their *own* titles and copy actions — and
 * which of those four pieces each parameter selects. `qrCodeData` is recorded once set and once
 * `null` here because the wrapper is what forwards it, and a wrapper that dropped the argument
 * would leave the component test green.
 *
 * The three states are chosen so each `if` arm of the wrapper is isolated: `bothHashesAndQr`
 * composes both `HashSection`s (`identityHash != null`, `destinationHash != null`);
 * `identityHashOnly` keeps the first arm and drops the second, which is what a caller with an
 * identity but no LXMF destination hands the dialog; `nullHashesAndNullQr` drops both hash arms
 * and the QR image, leaving only the Share button. Each tree is therefore paired with a *count*
 * of copy actions and of QR images rather than only with labels: a wrapper that composed one
 * hash section twice, or that composed the destination section with the identity title, would
 * still contain every string named below.
 *
 * The QR payload is a fixed identity fixture ([IDENTITY_HASH], [DESTINATION_HASH],
 * [QR_PAYLOAD]) and every golden waits for the loaded QR image before capturing, so the recorded
 * tree is always the bitmap frame and never the text-free spinner frame: `QrCodeImage` generates
 * on `Dispatchers.Default` (`QrCodeComposables.kt:96-113`), outside the Compose test clock, and
 * the two failure strings it can render instead are asserted absent in every QR state below.
 *
 * The dialog hosts its content in its own window, so the goldens go through the shared
 * `snapshotAllWindows()`, which dumps every window in a deterministic order.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts`
 * to rewrite the files under `app/src/test/resources/semantics/` instead of asserting; compare
 * runs must omit the flag entirely (plan §7.0, vacuous-compare hazard).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IdentityQrCodeDialogSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /**
     * The state all three production callers hand the dialog
     * (`SettingsScreen.kt:722`, `ChatsScreen.kt:685`, `CompletePage.kt:229`): both hashes known
     * and a QR payload set, so the dialog shows the app bar with its Close action, the display
     * name, the QR image and scan hint, the Share button, and below it the identity section and
     * the destination section, each with its own title, its own hash text and its own Copy action.
     */
    @Test
    fun bothHashesAndQrData_matchesSemanticsSnapshot() {
        renderDialog(
            identityHash = IDENTITY_HASH,
            destinationHash = DESTINATION_HASH,
            qrCodeData = QR_PAYLOAD,
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.identity_qr_title),
            resText(R.string.identity_qr_close),
            DISPLAY_NAME,
            resText(R.string.qr_composables_qr_code),
            resText(R.string.identity_qr_scan_hint),
            resText(R.string.identity_share_identity),
            resText(R.string.identity_hash),
            IDENTITY_HASH,
            resText(R.string.identity_destination_hash_lxmf),
            DESTINATION_HASH,
            resText(R.string.qr_composables_copy),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.qr_composables_no_data),
            resText(R.string.qr_composables_generate_failed),
        )
        assertActionCount(resText(R.string.qr_composables_copy), 2)
        assertQrImageCount(1)
        assertSnapshot(
            "IdentityQrCodeDialog-bothHashesAndQr",
            "displayName 'Alice', identityHash and destinationHash both set, qrCodeData set: app bar " +
                "'Your Identity' with the 'Close' action, the display name, the QR image (content " +
                "description 'QR Code') and its scan hint, then the slot: the full-width 'Share " +
                "Identity' button, a divider, the 'Identity Hash' section showing the identity hash " +
                "with its own 'Copy' action, and the 'Destination Hash (LXMF)' section showing the " +
                "destination hash with its own 'Copy' action",
            tree,
        )
    }

    /**
     * `destinationHash = null` — the arm of `IdentityQrCodeDialog.kt:65` that the component test
     * cannot reach, since the component never sees a hash at all. The identity section must stay
     * whole above the gap, so a wrapper that fell back to one title for both sections or that
     * composed the destination section with an empty hash reddens here rather than shipping a
     * dialog that shows a blank "Destination Hash (LXMF)" row.
     */
    @Test
    fun identityHashOnly_matchesSemanticsSnapshot() {
        renderDialog(
            identityHash = IDENTITY_HASH,
            destinationHash = null,
            qrCodeData = QR_PAYLOAD,
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.identity_hash),
            IDENTITY_HASH,
            resText(R.string.identity_share_identity),
            resText(R.string.qr_composables_qr_code),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.identity_destination_hash_lxmf),
            DESTINATION_HASH,
            resText(R.string.qr_composables_generate_failed),
        )
        assertActionCount(resText(R.string.qr_composables_copy), 1)
        assertQrImageCount(1)
        assertSnapshot(
            "IdentityQrCodeDialog-identityHashOnly",
            "displayName 'Alice', identityHash set and destinationHash = null, qrCodeData set: every " +
                "node of the full dialog except the 'Destination Hash (LXMF)' section, which is not " +
                "composed at all — one 'Copy' action under the 'Identity Hash' title and nothing " +
                "below it",
            tree,
        )
    }

    /**
     * The empty dialog: `identityHash`, `destinationHash` and `qrCodeData` all `null`. This pins
     * that the wrapper degrades to name-plus-Share rather than to an error state — no QR image,
     * no scan hint, no hash section, and therefore no copy action anywhere in the window, while
     * Close and Share (and with them the dialog's two callbacks) remain reachable.
     */
    @Test
    fun nullHashesAndNullQrData_matchesSemanticsSnapshot() {
        renderDialog(
            identityHash = null,
            destinationHash = null,
            qrCodeData = null,
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.identity_qr_title),
            resText(R.string.identity_qr_close),
            DISPLAY_NAME,
            resText(R.string.identity_share_identity),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.identity_qr_scan_hint),
            resText(R.string.identity_hash),
            resText(R.string.identity_destination_hash_lxmf),
            IDENTITY_HASH,
            DESTINATION_HASH,
            resText(R.string.qr_composables_qr_code),
            resText(R.string.qr_composables_no_data),
        )
        assertActionCount(resText(R.string.qr_composables_copy), 0)
        assertQrImageCount(0)
        assertSnapshot(
            "IdentityQrCodeDialog-nullHashesAndNullQr",
            "displayName 'Alice', identityHash = null, destinationHash = null, qrCodeData = null: app " +
                "bar 'Your Identity' with the 'Close' action and the display name, then only the " +
                "full-width 'Share Identity' button — no QR image, no scan hint, no hash section, " +
                "no copy action",
            tree,
        )
    }

    private fun renderDialog(
        identityHash: String?,
        destinationHash: String?,
        qrCodeData: String?,
    ) {
        composeRule.setContent {
            IdentityQrCodeDialog(
                displayName = DISPLAY_NAME,
                identityHash = identityHash,
                destinationHash = destinationHash,
                qrCodeData = qrCodeData,
                onDismiss = {},
                onShareClick = {},
            )
        }
        if (qrCodeData != null) {
            waitForQrBitmap()
        } else {
            composeRule.waitForIdle()
        }
    }

    /**
     * Wait for the QR bitmap instead of sleeping: the bitmap is generated on
     * [kotlinx.coroutines.Dispatchers.Default] (`QrCodeComposables.kt:102`), outside the Compose
     * test clock, so a golden captured right after `setContent` could record the spinner.
     */
    private fun waitForQrBitmap() {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule
                .onAllNodes(hasContentDescription(resText(R.string.qr_composables_qr_code), substring = false), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    /**
     * The number of copy actions in the tree, matched on the published content description and
     * required to carry a click action, so a rendered-but-inert copy row cannot satisfy the count.
     */
    private fun assertActionCount(
        copyDescription: String,
        expected: Int,
    ) {
        val found = composeRule
            .onAllNodes(hasContentDescription(copyDescription, substring = false) and hasClickAction())
            .fetchSemanticsNodes()
            .size
        assertEquals(
            "expected $expected copy action(s) in the dialog, found $found",
            expected,
            found,
        )
    }

    /** How many loaded QR images the tree exposes (0 when the image branch is not composed). */
    private fun assertQrImageCount(expected: Int) {
        val found = composeRule
            .onAllNodes(hasContentDescription(resText(R.string.qr_composables_qr_code), substring = false))
            .fetchSemanticsNodes()
            .size
        assertEquals(
            "expected $expected loaded QR image node(s) in the dialog, found $found",
            expected,
            found,
        )
    }

    /** Guards against a snapshot that captured the wrong root: the tree must name [expected]. */
    private fun assertTreeHasContent(
        tree: String,
        vararg expected: String,
    ) {
        val missing = expected.filterNot { tree.contains(it) }
        assertTrue(
            "Semantics snapshot is missing $missing; the captured tree was:\n$tree",
            missing.isEmpty(),
        )
    }

    /** The counter-claim: none of [absent] may appear, so a guarded branch cannot have leaked in. */
    private fun assertTreeLacksContent(
        tree: String,
        vararg absent: String,
    ) {
        val leaked = absent.filter { tree.contains(it) }
        assertTrue(
            "Semantics snapshot must not contain $leaked; the captured tree was:\n$tree",
            leaked.isEmpty(),
        )
    }

    private fun assertSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = snapshotFile(name)
        val contents = "# $state\n${tree.trimEnd()}\n"
        if (recordRequested()) {
            file.parentFile?.mkdirs()
            file.writeText(contents, Charsets.UTF_8)
            return
        }
        assertTrue(
            "Semantics snapshot '${file.path}' is missing. Re-run with -PrecordTexts to record it.",
            file.exists(),
        )
        assertTrue(
            "Semantics snapshot '${file.path}' is ${file.length()} bytes: an empty golden compares " +
                "against nothing and passes vacuously. Delete the file and re-record.",
            file.length() > 0L,
        )
        assertEquals(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional)",
            file.readText(Charsets.UTF_8).trim(),
            contents.trim(),
        )
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** `ui/src/test/resources/semantics`, resolved from either the module or the repo root. */
    private fun snapshotFile(name: String): File = File(semanticsDir(), "$name.txt")

    private fun semanticsDir(): File {
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return it }
        var dir = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics")
    }

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    private companion object {
        /**
         * The fixed identity fixture every golden here is captured with. The hashes are the
         * shapes the app produces (32 hex identity chars, an LXMF destination), and the QR
         * payload is a pure function of them, so the recorded trees — including the loaded QR
         * image node — are the same on every machine and run.
         */
        const val DISPLAY_NAME = "Alice"
        const val IDENTITY_HASH = "7f3a9c11d0e4b28a5c6d7e8f90123456"
        const val DESTINATION_HASH = "lxa5demo0lxdst0000000000000000000000000000"
        const val QR_PAYLOAD = "columba:identity:7f3a9c11d0e4b28a5c6d7e8f90123456"
    }
}
