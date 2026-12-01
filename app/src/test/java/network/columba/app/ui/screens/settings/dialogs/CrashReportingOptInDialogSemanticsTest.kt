package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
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
 * Layer A (harness plan §1) for [CrashReportingOptInDialog]: the merged
 * accessibility tree of the one-time crash-reporting consent dialog recorded as
 * text, so a later extraction of the settings dialogs into `:ui` can be shown
 * to expose the same nodes unchanged — the consent title, the full privacy
 * description (what is and is not sent to Sentry), and the Enable / Not now
 * actions (the leading bug icon is `contentDescription = null` on purpose).
 *
 * `AlertDialog` composes into its own window, i.e. a second semantics root next
 * to the host activity's one. Rather than grab a root blindly (which can
 * capture the empty host window and record a blank golden), this test walks
 * every reachable root and keeps only the roots that carry the dialog title,
 * so a wrong-root capture fails loudly.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the file under `app/src/test/resources/semantics/`
 * instead of asserting against it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CrashReportingOptInDialogSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun defaultDialog_matchesSemanticsSnapshot() {
        composeRule.setContent {
            CrashReportingOptInDialog(
                onEnable = {},
                onDismiss = {},
            )
        }
        composeRule.waitForIdle()
        val tree = dialogTree()
        assertSnapshot(
            name = "CrashReportingOptInDialog-default",
            state = "One-time consent prompt: title 'Help improve Columba?', full Sentry privacy " +
                "description, Enable and Not now text buttons",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            TITLE,
            BODY_FRAGMENT,
            ENABLE_LABEL,
            NOT_NOW_LABEL,
        )
    }

    /**
     * The dialog's merged semantics tree. [androidx.compose.material3.AlertDialog]
     * composes into its own window, so every root is snapshotted and only roots
     * carrying the dialog title are kept.
     */
    private fun dialogTree(): String {
        val collection = composeRule.onAllNodes(isRoot())
        val count = collection.fetchSemanticsNodes().size
        // REMOVE-AFTER-#1332 — the AlertDialog's scrolling text column leaks a
        // per-JVM identity hash into its clip shape (ScrollableClipShape@…);
        // normalized() folds them so recording and comparison agree across runs.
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
        const val TITLE = "Help improve Columba?"
        const val BODY_FRAGMENT = "Message contents, contacts, keys and peer identifiers are excluded"
        const val ENABLE_LABEL = "Enable"
        const val NOT_NOW_LABEL = "Not now"
    }
}
