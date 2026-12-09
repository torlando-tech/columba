package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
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
 * Layer A for the relay status icons of `MessageStatusIndicator`
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1). The indicator is an icon
 * renderer: glyph statuses paint a `Text`, the two relay statuses paint an `Icon`
 * whose only externally visible surface is its `contentDescription`, and everything
 * else paints nothing (issue note: snapshot the icon node). So each relay state is
 * recorded from its own icon node.
 *
 * What this pins for the `:ui` extraction: which accessibility label each relay
 * status exposes — the strings are resolved from `@StringRes` at the UI edge, so a
 * remapped resource or a dropped `contentDescription` changes the recorded node.
 * `snapshotTree` carries no image data, so which `ImageVector` is drawn is out of
 * reach here as well as in [MessageStatusIndicatorModelTest]; see
 * `.scratch/ui-extraction-harness/findings/relay-icon-choice-is-pixel-only.md`.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them (omit the flag to compare — `-PrecordTexts=false`
 * still records, see `app/build.gradle.kts:409`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MessageStatusIndicatorModelSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun uploadingToRelay_matchesSemanticsSnapshot() {
        renderIndicator(status = "retrying_propagated")
        val tree = iconTree(SENDING_LABEL)
        assertSnapshot(
            name = "MessageStatusIndicator-relayUploading",
            state = "Status 'retrying_propagated': the CloudUpload icon labeled 'Sending to relay network'",
            tree = tree,
        )
        assertSnapshotHasContent(tree, SENDING_LABEL)
    }

    @Test
    fun storedOnRelay_matchesSemanticsSnapshot() {
        renderIndicator(status = "propagated")
        val tree = iconTree(STORED_LABEL)
        assertSnapshot(
            name = "MessageStatusIndicator-relayStored",
            state = "Status 'propagated': the CloudDone icon labeled 'Stored on relay network'",
            tree = tree,
        )
        assertSnapshotHasContent(tree, STORED_LABEL)
    }

    private fun renderIndicator(status: String) {
        composeRule.setContent {
            MaterialTheme {
                MessageStatusIndicator(status = status, color = Color.Black)
            }
        }
        composeRule.waitForIdle()
    }

    private fun iconTree(label: String): String =
        composeRule
            .onNodeWithContentDescription(label)
            .snapshotTree()

    /** Guards against an empty scaffold where the icon node should be. */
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
        const val SENDING_LABEL = "Sending to relay network"

        const val STORED_LABEL = "Stored on relay network"
    }
}
