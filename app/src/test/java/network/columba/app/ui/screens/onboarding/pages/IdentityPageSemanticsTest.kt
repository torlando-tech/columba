package network.columba.app.ui.screens.onboarding.pages

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasSetTextAction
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
 * Layer A for [IdentityPage] (`.scratch/ui-extraction-harness/plan-harness.md` §2):
 * the merged accessibility tree with no display name yet (placeholder
 * "Anonymous Peer" governs the field state) and with one entered. Continue is
 * never disabled on this page (empty name is legal), so both goldens carry the
 * full navigation row; the two states differ exactly in the text field value.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IdentityPageSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun anonymousEmpty_matchesSemanticsSnapshot() {
        render(displayName = "")
        val tree = rootTree()
        assertSnapshot(
            name = "IdentityPage-anonymousEmpty",
            state = "no display name yet: empty text field governed by the 'Anonymous Peer' placeholder, helper copy, Back/Continue",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Your Identity",
            "Display Name",
            "You can change this anytime, or create multiple identities for different contexts.",
            "Back",
            "Continue",
        )
        assertTreeLacksContent(tree, "Alice")
        // The placeholder text is not part of the semantics tree, so the
        // anonymous path is pinned at the field itself: it must be empty.
        assertEquals("", editableText())
    }

    @Test
    fun named_matchesSemanticsSnapshot() {
        render(displayName = "Alice")
        val tree = rootTree()
        assertSnapshot(
            name = "IdentityPage-named",
            state = "display name 'Alice' entered into the field",
            tree = tree,
        )
        assertTreeHasContent(tree, "Alice")
        assertEquals("Alice", editableText())
    }

    /** The display-name field's live editable value (placeholders are not semantics). */
    private fun editableText(): String {
        val node = composeRule.onNode(hasSetTextAction()).fetchSemanticsNode()
        return node.config[SemanticsProperties.EditableText].text
    }

    private fun render(displayName: String) {
        composeRule.setContent {
            MaterialTheme {
                IdentityPage(
                    displayName = displayName,
                    onDisplayNameChange = {},
                    onBack = {},
                    onContinue = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** The merged tree of the single rendered composition root. */
    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the expected strings the state is supposed to expose, not just an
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
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }
}
