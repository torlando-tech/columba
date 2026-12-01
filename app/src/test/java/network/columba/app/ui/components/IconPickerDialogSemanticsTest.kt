package network.columba.app.ui.components

import android.app.Application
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
 * Layer A (harness plan §1) for [IconPickerDialog]: the accessibility tree of one
 * dialog state, committed as text under `app/src/test/resources/semantics/`.
 *
 * The captured state is the dialog's resting shape — an icon already chosen, no
 * search query — which is the subtree a TalkBack user hears first: the preview
 * label with the selected icon's name, both color readouts (`#1E88E5`,
 * `#FFFFFF`), the tap-a-color hint, the search field with its leading "Search"
 * icon, the first curated category headers, the "search to find any of N icons"
 * hint, and Save/Clear/Cancel. The preview row's MDI glyphs are private-use-area
 * characters, so the icon name text next to them is the only thing that says
 * which icon is selected; that is pinned here because the grid items themselves
 * carry no labels at all.
 *
 * The window is pinned to a phone shape (`w411dp-h891dp`) rather than
 * Robolectric's default ~470x320dp viewport, so the LazyColumn composes the same
 * handful of category headers on every machine, and the golden is what a layout
 * or ordering change trips over.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp")
class IconPickerDialogSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun iconPickerDialog_heartSelectedWithoutQuery_matchesRecordedSemanticsTree() {
        composeRule.setContent {
            IconPickerDialog(
                currentIconName = "heart",
                currentForegroundColor = "FFFFFF",
                currentBackgroundColor = "1E88E5",
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        assertMatchesRecordedSnapshot(snapshotAllWindows())
    }

    /**
     * The merged (what TalkBack sees) semantics tree of every window.
     *
     * `AlertDialog` composes into its own window, i.e. a second semantics root
     * next to the activity's empty one, so `onRoot()` is not usable — it resolves
     * exactly one root. Root dumps are sorted so the golden does not depend on the
     * order the windows happened to register in.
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
     * an autofill payload to the search field, and `printToString` renders that
     * object by identity (`AndroidFillableData@2cade027`), so the line changes
     * with every composition and would make the golden drift without any screen
     * change. Nothing else in the dialog prints an object identity.
     */
    private fun withoutVolatileIdentity(dump: String): String =
        dump.lines()
            .filterNot { it.contains("FillableData = ") }
            .joinToString("\n")

    /**
     * Compares [actual] with `app/src/test/resources/semantics/IconPickerDialog.txt`.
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
        const val SNAPSHOT_PATH = "src/test/resources/semantics/IconPickerDialog.txt"

        const val SNAPSHOT_COMMENT_PREFIX = "#"

        val SNAPSHOT_HEADER =
            """
            # Layer A semantics snapshot for IconPickerDialog (harness issue 016).
            # State: dialog freshly opened with currentIconName = "heart",
            #   currentForegroundColor = "FFFFFF", currentBackgroundColor = "1E88E5",
            #   empty search query (curated-category browsing, first headers composed in the
            #   300dp-tall LazyColumn), Clear button visible because an icon is set,
            #   no slider/category touched and no user interaction.
            # Rendering: merged semantics tree of every window (AlertDialog is its own root),
            #   device qualifiers w411dp-h891dp; node ids, bounds and the autofill payload's
            #   identity hash stripped.
            #
            """.trimIndent() + "\n"
    }
}
