package network.columba.app.ui.components

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.data.model.NotificationPrivacyLevel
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
 * Layer A for the notification-privacy chooser
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * tree of [NotificationPrivacyChooser] recorded as text, pinning which radio row
 * carries the selected state (exactly one, per [NotificationPrivacyLevel] entry)
 * and the `[Disabled]` marker the `enabled` flag drives.
 *
 * Record mode follows the text-goldens convention ([TextGoldens]): run the
 * unit-test task with `-PrecordTexts` to rewrite the files under
 * `app/src/test/resources/semantics/` instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NotificationPrivacyChooserSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun fullSelectedChooser_matchesSemanticsSnapshot() {
        renderChooser(selected = NotificationPrivacyLevel.FULL)
        val tree = rootTree()
        assertSnapshot(
            name = "NotificationPrivacyChooser-fullSelected",
            state = "selected = FULL: all three levels with name + description, only the 'Name and message' row selected",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Name and message",
            "Name only",
            "No name or message",
            "Selected = 'true'",
        )
        assertEquals("exactly one selected row", 1, countOccurrences(tree, "Selected = 'true'"))
    }

    @Test
    fun noneSelectedChooser_matchesSemanticsSnapshot() {
        renderChooser(selected = NotificationPrivacyLevel.NONE)
        val tree = rootTree()
        assertSnapshot(
            name = "NotificationPrivacyChooser-noneSelected",
            state = "selected = NONE: same three levels, the selected flag moved to the 'No name or message' row",
            tree = tree,
        )
        assertTreeHasContent(tree, "No name or message", "Selected = 'true'")
        assertEquals("exactly one selected row", 1, countOccurrences(tree, "Selected = 'true'"))
    }

    @Test
    fun disabledChooser_matchesSemanticsSnapshot() {
        renderChooser(selected = NotificationPrivacyLevel.NAME_ONLY, enabled = false)
        val tree = rootTree()
        assertSnapshot(
            name = "NotificationPrivacyChooser-disabled",
            state = "enabled = false with NAME_ONLY selected: every row carries the [Disabled] marker, selection stays on 'Name only'",
            tree = tree,
        )
        assertTreeHasContent(tree, "Name only", "Selected = 'true'", "Disabled")
    }

    private fun renderChooser(
        selected: NotificationPrivacyLevel,
        enabled: Boolean = true,
    ) {
        render {
            NotificationPrivacyChooser(
                selected = selected,
                onSelect = {},
                enabled = enabled,
            )
        }
    }

    private fun render(content: @Composable () -> Unit) {
        composeRule.setContent {
            content()
        }
        composeRule.waitForIdle()
    }

    /** The merged tree of the single rendered composition root. */
    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the [expected] strings the state is supposed to expose, not just an
     * empty scaffold.
     */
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

    /** Same record switch as [TextGoldens]: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return File(it, "$name.txt") }
        var dir = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }

    /** Number of non-overlapping occurrences of [needle] in [tree]. */
    private fun countOccurrences(
        tree: String,
        needle: String,
    ): Int {
        var count = 0
        var index = tree.indexOf(needle)
        while (index >= 0) {
            count++
            index = tree.indexOf(needle, index + needle.length)
        }
        return count
    }
}
