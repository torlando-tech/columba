package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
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
 * Layer A for [IncomingCallActivityScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): the merged accessibility
 * tree of the real screen for the two caller-label shapes — the `callerName`
 * supplied by the hosting activity and the formatted-hash fallback when it is
 * null — so the extraction to `:ui` can be shown to expose the same caller
 * label, action buttons and content descriptions.
 *
 * This composable is callback-driven (no ViewModel), so the goldens capture the
 * pure presentation contract the `IncomingCallActivity` relies on.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IncomingCallActivityScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun unknownCaller_matchesSemanticsSnapshot() {
        render(callerName = null)
        val tree = rootTree()
        assertSnapshot(
            name = "IncomingCallActivityScreen-unknownCaller",
            state = "incoming call with no caller name: formatted-hash label, 'Incoming Voice Call', Decline + Answer buttons",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "010203...0e0f10",
            "Incoming Voice Call",
            "Decline call",
            "Answer call",
            "Decline",
            "Answer",
        )
    }

    @Test
    fun knownCaller_matchesSemanticsSnapshot() {
        render(callerName = "Alice")
        val tree = rootTree()
        assertSnapshot(
            name = "IncomingCallActivityScreen-knownCaller",
            state = "incoming call whose host resolved the caller to 'Alice': caller name label replaces the formatted hash",
            tree = tree,
        )
        assertTreeHasContent(tree, "Alice", "Incoming Voice Call", "Decline call", "Answer call")
        assertTreeLacksContent(tree, "010203...0e0f10")
    }

    private fun render(callerName: String?) {
        composeRule.setContent {
            MaterialTheme {
                IncomingCallActivityScreen(
                    identityHash = IDENTITY_HASH,
                    callerName = callerName,
                    onAnswer = {},
                    onDecline = {},
                )
            }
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

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        // Module-aware, mirroring AddContactConfirmationDialogSemanticsTest: the
        // task's working dir is the module when run from :ui, the repo root otherwise.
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

    private companion object {
        const val IDENTITY_HASH = "0102030405060708090a0b0c0d0e0f10"
    }
}
