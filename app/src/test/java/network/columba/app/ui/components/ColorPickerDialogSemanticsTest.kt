package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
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
 * Layer A (harness plan §1) for [ColorPickerDialog]: the accessibility tree of
 * one dialog state, committed as text under `app/src/test/resources/semantics/`.
 *
 * The golden is the characterization contract for the extraction to `:ui`:
 * every label, every slider value readout, the hex field's value and the
 * enabled/merge shape of the preset row are pinned. A modifier or semantics
 * change that drops a label, unmerges a node that TalkBack used to see, or
 * renames a readout fails here.
 *
 * `ColorPickerDialog` has no `testTag` or `contentDescription` anywhere, so the
 * snapshot's meaningful content is the dialog's texts plus the click actions on
 * the nine preset swatches; that is precisely what a screen-reader user gets.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ColorPickerDialogSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun colorPickerDialog_initialMaterialBlueState_matchesRecordedSemanticsTree() {
        composeRule.setContent {
            ColorPickerDialog(
                initialColor = INITIAL_COLOR,
                onConfirm = {},
                onDismiss = {},
            )
        }

        assertMatchesRecordedSnapshot(snapshotAllWindows())
    }

    /**
     * The merged (what TalkBack sees) semantics tree of every window.
     *
     * `AlertDialog` composes into its own window, i.e. a second semantics root
     * next to the activity's empty one, so `onRoot()` is not usable — it
     * resolves exactly one root. Root dumps are sorted so the golden does not
     * depend on the order the windows happened to register in.
     */
    private fun snapshotAllWindows(): String {
        val roots = composeRule.onAllNodes(isRoot())
        val windowCount = roots.fetchSemanticsNodes().size
        return (0 until windowCount)
            .map { roots[it].snapshotTree() }
            .map(::withoutVolatileIdentity)
            .sorted()
            .joinToString("\n\n")
    }

    /**
     * Drops the `FillableData` property line from a tree dump. Compose attaches
     * an autofill payload to the hex field, and [printToString] renders that
     * object by identity (`AndroidFillableData@2cade027`), so the line changes
     * with every composition and would make the golden drift without any screen
     * change. Nothing else in the dialog prints an object identity.
     */
    private fun withoutVolatileIdentity(dump: String): String =
        dump.lines()
            .filterNot { it.contains("FillableData = ") }
            .joinToString("\n")

    /**
     * Compares [actual] with `app/src/test/resources/semantics/ColorPickerDialog.txt`.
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
        val INITIAL_COLOR = Color(0xFF2196F3)

        const val SNAPSHOT_PATH = "src/test/resources/semantics/ColorPickerDialog.txt"

        const val SNAPSHOT_COMMENT_PREFIX = "#"

        val SNAPSHOT_HEADER =
            """
            # Layer A semantics snapshot for ColorPickerDialog (harness issue 010).
            # State: dialog freshly opened, initialColor = Color(0xFF2196F3) (material blue),
            #   default title (stringResource R.string.color_picker_title), hex field showing the
            #   generated hex, no slider touched, Confirm/Cancel unfocused, no user interaction.
            # Rendering: merged semantics tree of every window (AlertDialog is its own root);
            #   node ids and bounds stripped by snapshotTree().
            #
            """.trimIndent() + "\n"
    }
}
