package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A (harness plan §1) for [ScrollableAlertDialog]: the accessibility tree of
 * the freshly-opened dialog, committed as text under
 * `app/src/test/resources/semantics/`.
 *
 * The golden pins the helper's composition shape: the icon, title and text slots
 * render as Material3 `AlertDialog` slots, the text body is wrapped in the
 * height-capped scrollable column (the helper's reason to exist — its scroll
 * semantics are on the wrapper node, not the content), and both caller buttons
 * are reachable click targets. A refactor that drops a slot, unwraps the
 * scroll container, or changes the merged click targets fails here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ScrollableAlertDialogSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun scrollableAlertDialog_freshlyOpened_matchesRecordedSemanticsTree() {
        composeRule.setContent {
            ScrollableAlertDialog(
                onDismissRequest = {},
                icon = { Text("HelperIcon") },
                title = { Text("HelperTitle") },
                text = {
                    Text("Helper body line one. Helper body line two, long enough to wrap.")
                },
                confirmButton = {
                    TextButton(onClick = {}) { Text("Confirm") }
                },
                dismissButton = {
                    TextButton(onClick = {}) { Text("Dismiss") }
                },
            )
        }

        assertMatchesRecordedSnapshot(composeRule.snapshotAllWindows())
    }

    /**
     * Compares [actual] with `app/src/test/resources/semantics/ScrollableAlertDialog.txt`.
     * A missing golden is recorded and the test fails, so a first run can never
     * pass vacuously: the recorded tree has to be reviewed and committed. Header
     * lines — any line starting with `#` at column 0 — document the captured
     * state and are excluded from the comparison; no tree line starts there.
     */
    private fun assertMatchesRecordedSnapshot(actual: String) {
        val file = snapshotFile()
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(SNAPSHOT_HEADER + actual, Charsets.UTF_8)
            fail("Recorded new semantics snapshot at ${file.path}. Review it, then re-run to compare.")
        }
        val recorded = file.readText(Charsets.UTF_8)
            .lines()
            .filterNot { it.startsWith(SNAPSHOT_COMMENT_PREFIX) }
            .joinToString("\n")
            .trim()
        assertEquals(
            "Semantics tree drifted from ${file.path}; re-record only if the change is intentional.",
            recorded,
            actual.trim(),
        )
    }

    private fun snapshotFile(): File {
        val cwd = File("").absoluteFile
        if (File(cwd, "settings.gradle.kts").exists()) return File(cwd, "app/$SNAPSHOT_PATH")
        if (File(cwd, "src/test/resources").isDirectory) return File(cwd, SNAPSHOT_PATH)
        var dir: File = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/$SNAPSHOT_PATH")
    }

    private companion object {
        const val SNAPSHOT_PATH = "src/test/resources/semantics/ScrollableAlertDialog.txt"

        const val SNAPSHOT_COMMENT_PREFIX = "#"

        val SNAPSHOT_HEADER =
            """
            # Layer A semantics snapshot for ScrollableAlertDialog (harness plan §1).
            # State: dialog freshly opened via the default helper slots — icon text
            #   'HelperIcon', title 'HelperTitle', two-line body text, confirm 'Confirm',
            #   dismiss 'Dismiss', no interaction, default (fit) window.
            # Rendering: merged semantics tree of every window (AlertDialog is its own root);
            #   node ids and bounds stripped by snapshotTree(). The body's scrollable wrapper
            #   publishes its scroll semantics even when the content fits.
            #
            """.trimIndent() + "\n"
    }
}
