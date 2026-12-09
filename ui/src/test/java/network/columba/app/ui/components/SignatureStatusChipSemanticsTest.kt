package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import network.columba.app.domain.model.SignatureStatus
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
 * Layer A (harness plan §1) for [SignatureStatusChip]: the merged accessibility
 * tree of each visible signature state recorded as text — the warning/error label
 * plus the `Error` semantics the chip attaches for [SignatureStatus.INVALID] and
 * only for it. The `VERIFIED`/`null` states render nothing, which layer B pins; a
 * golden there would only record the empty root, so it is not recorded.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SignatureStatusChipSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun sourceUnknown_matchesSemanticsSnapshot() {
        composeRule.setContent {
            SignatureStatusChip(SignatureStatus.SOURCE_UNKNOWN)
        }
        val tree = composeRule.onRoot().snapshotTree()
        assertSnapshot(
            name = "SignatureStatusChip-source-unknown",
            state = "status = SOURCE_UNKNOWN (warning chip, label 'Sender identity unknown', no Error semantics)",
            tree = tree,
        )
        assertSnapshotHasContent(tree, "Sender identity unknown")
    }

    @Test
    fun unverified_matchesSemanticsSnapshot() {
        composeRule.setContent {
            SignatureStatusChip(SignatureStatus.UNVERIFIED)
        }
        val tree = composeRule.onRoot().snapshotTree()
        assertSnapshot(
            name = "SignatureStatusChip-unverified",
            state = "status = UNVERIFIED (warning chip, label 'Signature not verified', no Error semantics)",
            tree = tree,
        )
        assertSnapshotHasContent(tree, "Signature not verified")
    }

    @Test
    fun invalid_matchesSemanticsSnapshot() {
        composeRule.setContent {
            SignatureStatusChip(SignatureStatus.INVALID)
        }
        val tree = composeRule.onRoot().snapshotTree()
        assertSnapshot(
            name = "SignatureStatusChip-invalid",
            state = "status = INVALID (error chip, label 'Invalid signature', Error semantics 'Signature verification failed')",
            tree = tree,
        )
        assertSnapshotHasContent(tree, "Invalid signature", VERIFICATION_ERROR)
    }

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

    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }

    private companion object {
        const val VERIFICATION_ERROR = "Signature verification failed"
    }
}
