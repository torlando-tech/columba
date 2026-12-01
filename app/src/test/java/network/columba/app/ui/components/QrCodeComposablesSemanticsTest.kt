package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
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
 * Layer A (harness plan §1) for the QR-code components in `QrCodeComposables.kt`:
 * the merged accessibility tree of [QrCodeImage] (loaded and blank-data states)
 * and of [HashSection], recorded as text, so a later extraction of
 * `ui/components` into `:ui` can be shown to expose the same nodes unchanged —
 * the QR image's content description, the blank-data error text, and the hash
 * section's title, monospace value and Copy button.
 *
 * None of these composables opens its own window in the states captured here,
 * so the golden is taken from the single test root rather than by walking all
 * roots. Volatile per-run values are folded out by the shared
 * [snapshotTree] sanitizer plus [normalized] (same `REMOVE-AFTER-#1332`
 * stopgap as the sibling wave-1 semantics tests).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class QrCodeComposablesSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun qrCodeImageLoaded_matchesSemanticsSnapshot() {
        composeRule.setContent { QrCodeImage(data = QR_DATA) }
        waitForQrBitmap()
        val tree = composeRule.onRoot().snapshotTree().normalized()
        assertSnapshot(
            name = "QrCodeImage-loaded",
            state = "QR code generated for 'columba:identity:0123456789abcdef': image node with " +
                "content description 'QR Code', no spinner, no error text",
            tree = tree,
        )
        assertSnapshotHasContent(tree, QR_CONTENT_DESCRIPTION)
    }

    @Test
    fun qrCodeImageBlankData_matchesSemanticsSnapshot() {
        composeRule.setContent { QrCodeImage(data = "") }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule
                .onAllNodesWithText(NO_DATA_ERROR)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        val tree = composeRule.onRoot().snapshotTree().normalized()
        assertSnapshot(
            name = "QrCodeImage-blank",
            state = "data = \"\": error branch shows 'No data to encode'; no image, no spinner",
            tree = tree,
        )
        assertSnapshotHasContent(tree, NO_DATA_ERROR)
    }

    @Test
    fun hashSection_matchesSemanticsSnapshot() {
        composeRule.setContent {
            HashSection(
                title = HASH_TITLE,
                hash = PUBLIC_KEY_HASH,
                onCopy = {},
            )
        }
        composeRule.waitForIdle()
        val tree = composeRule.onRoot().snapshotTree().normalized()
        assertSnapshot(
            name = "HashSection-default",
            state = "Title 'Public Key Hash', monospace hash value, copy IconButton with " +
                "content description 'Copy'",
            tree = tree,
        )
        assertSnapshotHasContent(tree, HASH_TITLE, PUBLIC_KEY_HASH, COPY_CONTENT_DESCRIPTION)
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
     * Guards against a snapshot that captured the wrong tree: it must still
     * name the [expected] strings the composable is supposed to expose.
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
        const val QR_DATA = "columba:identity:0123456789abcdef"
        const val QR_CONTENT_DESCRIPTION = "QR Code"
        const val NO_DATA_ERROR = "No data to encode"
        const val HASH_TITLE = "Public Key Hash"
        const val PUBLIC_KEY_HASH = "0123456789abcdef0123456789abcdef"
        const val COPY_CONTENT_DESCRIPTION = "Copy"
    }
}
