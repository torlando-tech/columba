package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A (harness plan §1) for [IdentityQrCodeDialogContent]: the merged
 * accessibility tree of the full-screen identity dialog recorded as text, so a
 * later extraction of `ui/components` into `:ui` can be shown to expose the
 * same nodes unchanged — the app-bar title and its Close action, the display
 * name, the QR image and scan hint (present only when `qrCodeData != null`),
 * and whatever the `actionsContent` slot contributes.
 *
 * The dialog composes into its own window, i.e. a second semantics root next
 * to the host activity's one. Rather than grab a root blindly (which can
 * capture the empty host window and record a blank golden), this test walks
 * every reachable root and keeps only the roots that carry the dialog title,
 * so a wrong-root capture fails loudly.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IdentityQrCodeDialogContentSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun withQrData_matchesSemanticsSnapshot() {
        composeRule.setContent {
            IdentityQrCodeDialogContent(
                displayName = DISPLAY_NAME,
                qrCodeData = QR_DATA,
                onDismiss = {},
                actionsContent = {
                    HashSection(
                        title = HASH_TITLE,
                        hash = PUBLIC_KEY_HASH,
                        onCopy = {},
                    )
                },
            )
        }
        waitForQrBitmap()
        val tree = dialogTree()
        assertSnapshot(
            name = "IdentityQrCodeDialogContent-with-qr",
            state = "Default title 'Your Identity', display name 'Alice', QR data loaded " +
                "(QR image + scan hint), actionsContent slot filled with a HashSection",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            TITLE,
            DISPLAY_NAME,
            SCAN_HINT,
            QR_CONTENT_DESCRIPTION,
            HASH_TITLE,
            PUBLIC_KEY_HASH,
            COPY_CONTENT_DESCRIPTION,
        )
    }

    @Test
    fun withoutQrData_matchesSemanticsSnapshot() {
        composeRule.setContent {
            IdentityQrCodeDialogContent(
                displayName = DISPLAY_NAME,
                qrCodeData = null,
                onDismiss = {},
                actionsContent = {},
            )
        }
        composeRule.waitForIdle()
        val tree = dialogTree()
        assertSnapshot(
            name = "IdentityQrCodeDialogContent-without-qr",
            state = "Default title 'Your Identity', display name 'Alice', qrCodeData = null " +
                "(no QR image, no scan hint), empty actionsContent slot",
            tree = tree,
        )
        assertSnapshotHasContent(tree, TITLE, DISPLAY_NAME, CLOSE_CONTENT_DESCRIPTION)
        assertFalse(
            "The null-qr snapshot must not carry the scan hint; the guarded branch regressed.\n$tree",
            tree.contains(SCAN_HINT),
        )
    }

    /**
     * The QR bitmap is generated on [kotlinx.coroutines.Dispatchers.Default],
     * outside the Compose test clock; wait for the loaded image so the golden
     * never captures the (text-free) spinner frame.
     */
    private fun waitForQrBitmap() {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule
                .onAllNodes(hasContentDescription(QR_CONTENT_DESCRIPTION), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    /**
     * The dialog's merged semantics tree. The dialog content lives in its own
     * window, so every root is snapshotted and only roots carrying the dialog
     * title are kept.
     */
    private fun dialogTree(): String {
        val collection = composeRule.onAllNodes(isRoot())
        val count = collection.fetchSemanticsNodes().size
        // REMOVE-AFTER-#1332 — the dialog's verticalScroll Column leaks a per-JVM
        // identity hash into its clip shape (ScrollableClipShape@…); normalized()
        // folds them so recording and comparison agree across runs.
        val trees = (0 until count).map { collection[it].snapshotTree().normalized() }
        val dialogTrees = trees.filter { it.contains(TITLE) }
        assertTrue(
            "No semantics root carried the dialog title '$TITLE'; the snapshot captured the wrong " +
                "root.\nTrees were:\n${trees.joinToString("\n---\n")}",
            dialogTrees.isNotEmpty(),
        )
        return dialogTrees.joinToString("\n")
    }

    /**
     * Guards against a snapshot that captured the wrong root: the tree must
     * still name the [expected] strings the dialog is supposed to expose.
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
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }

    // REMOVE-AFTER-#1332 (W1B recipe, findings/harness-wave1-006-007-013.md §1)
    private fun String.normalized(): String = replace(identityHash) { "${it.groupValues[1]}@<id>" }

    // REMOVE-AFTER-#1332 — identity hashes are ints printed as 1-8 hex digits;
    // anchoring on the closing quote keeps ordinary text that contains '@' out.
    private val identityHash = Regex("""([A-Z][A-Za-z0-9_$.]*)@([0-9a-fA-F]{1,8})(?=')""")

    private companion object {
        const val TITLE = "Your Identity"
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
