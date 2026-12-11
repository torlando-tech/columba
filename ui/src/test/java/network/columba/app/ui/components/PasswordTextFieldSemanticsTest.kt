package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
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
 * Layer A for [PasswordTextField]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * tree recorded as text, pinning the password ergonomics every call site inherits —
 * a single-line outlined field that masks its glyphs ([Password]) and exposes no
 * visible text beyond the label, error, and supporting text slots.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `ui/src/test/resources/semantics/`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PasswordTextFieldSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    @Test
    fun maskedField_matchesSemanticsSnapshot() {
        composeTestRule.setContent {
            MaterialTheme {
                PasswordTextField(
                    value = "hunter2",
                    onValueChange = {},
                    label = { androidx.compose.material3.Text("Password") },
                    isError = true,
                    supportingText = { androidx.compose.material3.Text("Incorrect password") },
                )
            }
        }
        composeTestRule.waitForIdle()

        val tree = composeTestRule.snapshotAllWindows()
        assertSnapshot(
            name = "PasswordTextField-masked",
            state = "masked password field with error and supporting text",
            tree = tree,
        )
        assertSnapshotHasContent(tree, "Password", "Incorrect password", "[Password]")
    }

    @Test
    fun revealedField_showsPlainText() {
        composeTestRule.setContent {
            MaterialTheme {
                PasswordTextField(
                    value = "hunter2",
                    onValueChange = {},
                    label = { androidx.compose.material3.Text("Password") },
                    visible = true,
                )
            }
        }
        composeTestRule.waitForIdle()

        // The revealed state differs from the masked one in node text: the
        // characters render as text, while the masked golden above pins the
        // bullets. Node-text assertions live in PasswordTextFieldTest.
        val tree = composeTestRule.snapshotAllWindows()
        assertSnapshotHasContent(tree, "hunter2")
    }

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
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }
}
