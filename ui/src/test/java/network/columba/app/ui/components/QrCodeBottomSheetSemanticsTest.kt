package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
 * Layer A (harness plan §1) for [QrCodeBottomSheet]: the merged accessibility
 * tree of the QR entry sheet recorded as text, so a later extraction of
 * `ui/components` into `:ui` can be shown to expose the same nodes unchanged —
 * the title, and the Scan / Show options with their headline and supporting
 * texts (the leading icons are `contentDescription = null` on purpose).
 *
 * The sheet is a [androidx.compose.material3.ModalBottomSheet], whose content
 * lives in its own window; the golden is therefore taken through the shared
 * `snapshotAllWindows()` helper, which dumps every window deterministically.
 * [assertSnapshotHasContent] still fails the test loudly if the captured tree
 * is an empty scaffold rather than the sheet.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the file under `app/src/test/resources/semantics/`
 * instead of asserting against it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class QrCodeBottomSheetSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun defaultSheet_matchesSemanticsSnapshot() {
        composeRule.setContent {
            QrCodeBottomSheet(
                onDismiss = {},
                onScanQrCode = {},
                onShowQrCode = {},
            )
        }
        composeRule.waitForIdle()
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "QrCodeBottomSheet-default",
            state = "Sheet fully expanded: title 'QR Code', Scan QR Code and Show QR Code " +
                "options with supporting texts",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            TITLE,
            SCAN_TITLE,
            SCAN_SUPPORTING,
            SHOW_TITLE,
            SHOW_SUPPORTING,
        )
    }

    /**
     * Guards against a snapshot that captured the wrong root: the tree must
     * still name the [expected] strings the sheet is supposed to expose, not
     * just an empty scaffold.
     */
    private fun assertSnapshotHasContent(
        tree: String,
        vararg expected: String,
    ) {
        val missing = expected.filterNot { tree.contains(it) }
        assertTrue(
            "Semantics snapshot is missing $missing; the captured tree was:\n$tree",
            missing.isEmpty(),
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

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(
            if (File("src/test/resources/semantics").isDirectory()) {
                "src/test/resources/semantics"
            } else {
                "app/src/test/resources/semantics"
            },
            "$name.txt",
        )
    }

    private companion object {
        const val TITLE = "QR Code"
        const val SCAN_TITLE = "Scan QR Code"
        const val SCAN_SUPPORTING = "Scan a contact's QR code"
        const val SHOW_TITLE = "Show QR Code"
        const val SHOW_SUPPORTING = "Show your QR code for others to scan"
    }
}
