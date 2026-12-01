package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.ui.model.ThreadPillUi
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
 * Layer A for the message-header thread pill (threads-spec §5.1,
 * `.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * tree of [ThreadPill] recorded as text, so a later extraction of
 * `ui/components` into `:ui` can be shown to expose the same nodes — the label,
 * the leading unread dot, the trailing chevron, and the click label — unchanged.
 *
 * The tree is captured from the pill node itself (located by its click label)
 * rather than from the composition root, so the golden holds the control and not
 * the test scaffold.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThreadPillSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun mainPill_matchesSemanticsSnapshot() {
        composeRule.setContent {
            MaterialTheme {
                ThreadPill(pill = ThreadPillUi(isMain = true), onClick = {})
            }
        }
        composeRule.waitForIdle()
        val tree = pillTree("Switch thread: Main")
        assertSnapshot(
            name = "ThreadPill-main",
            state =
                "Main target: label 'Main', click label 'Switch thread: Main', " +
                    "trailing chevron, no leading unread dot",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            "Main",
            "Switch thread: Main",
        )
    }

    @Test
    fun threadWithUnread_matchesSemanticsSnapshot() {
        composeRule.setContent {
            MaterialTheme {
                ThreadPill(
                    pill = ThreadPillUi(isMain = false, title = "Trip planning", unreadCount = 3),
                    onClick = {},
                )
            }
        }
        composeRule.waitForIdle()
        val tree = pillTree("Switch thread: Trip planning, 3 unread")
        assertSnapshot(
            name = "ThreadPill-thread-unread",
            state =
                "Thread target with 3 unread: label 'Trip planning', leading unread dot, " +
                    "trailing chevron, unread click label",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            "Trip planning",
            "Switch thread: Trip planning, 3 unread",
        )
    }

    /** The pill subtree, captured from the node carrying [description] (the click label). */
    private fun pillTree(description: String): String =
        composeRule
            .onNodeWithContentDescription(description)
            .snapshotTree()
            .normalized()

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the [expected] strings the pill is supposed to expose, not just an
     * empty scaffold.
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
}
