package network.columba.app.ui.components

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
 * Layer A for the notification-permission warning card
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * tree of [NotificationPermissionWarningCard] recorded as text for the two states
 * it branches on — the system dialog can still appear, or Android has stopped
 * showing it — so a later extraction of `ui/components` into `:ui` can be shown to
 * expose the same title, body and action label per state.
 *
 * Record mode follows the text-goldens convention ([TextGoldens]): run the
 * unit-test task with `-PrecordTexts` to rewrite the files under
 * `app/src/test/resources/semantics/` instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NotificationPermissionWarningCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun grantableCard_matchesSemanticsSnapshot() {
        renderCard(permanentlyDenied = false)
        val tree = rootTree()
        assertSnapshot(
            name = "NotificationPermissionWarningCard-grantable",
            state = "permanentlyDenied = false: title, 'Android is blocking them' body, 'Grant permission' button (no 'Open app settings')",
            tree = tree,
        )
        assertTreeHasContent(tree, "Notifications are blocked", "Grant permission")
        assertTreeLacksContent(tree, "Open app settings", "no longer showing the permission dialog")
    }

    @Test
    fun permanentlyDeniedCard_matchesSemanticsSnapshot() {
        renderCard(permanentlyDenied = true)
        val tree = rootTree()
        assertSnapshot(
            name = "NotificationPermissionWarningCard-permanentlyDenied",
            state = "permanentlyDenied = true: same title, 'no longer showing the permission dialog' body, 'Open app settings' button (no 'Grant permission')",
            tree = tree,
        )
        assertTreeHasContent(tree, "Notifications are blocked", "no longer showing the permission dialog", "Open app settings")
        assertTreeLacksContent(tree, "Grant permission")
    }

    private fun renderCard(permanentlyDenied: Boolean) {
        render {
            NotificationPermissionWarningCard(
                permanentlyDenied = permanentlyDenied,
                onAction = {},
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

    private fun assertTreeLacksContent(
        tree: String,
        vararg forbidden: String,
    ) {
        val present = forbidden.filter { tree.contains(it) }
        assertTrue(
            "Semantics snapshot must not contain $present; the captured tree was:\n$tree",
            present.isEmpty(),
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
}
