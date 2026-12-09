package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A (semantics snapshot) of the extraction-equivalence harness for
 * [StarToggleButton] — `plan-harness.md` §3.
 *
 * Pins both toggle states, whose difference is the accessible label: unstarred
 * exposes "Save to contacts" and starred exposes "Remove from contacts" on an
 * otherwise identical `IconButton > Box > Icon` structure. The click contract is
 * pinned in [StarToggleButtonTest]; these goldens fix the semantics so the
 * isStarred → content-description mapping can not silently drift on extraction.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StarToggleButtonSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun unstarred_rendersRecordedSemanticsTree() {
        composeTestRule.setContent {
            StarToggleButton(isStarred = false, onClick = {})
        }
        composeTestRule.waitForIdle()

        assertSnapshotMatches(
            name = "StarToggleButtonUnstarred",
            state =
                "StarToggleButton(isStarred=false): IconButton > Box > Icon exposing the " +
                    "'Save to contacts' content description",
            tree = composeTestRule.onRoot().snapshotTree(),
        )
    }

    @Test
    fun starred_rendersRecordedSemanticsTree() {
        composeTestRule.setContent {
            StarToggleButton(isStarred = true, onClick = {})
        }
        composeTestRule.waitForIdle()

        assertSnapshotMatches(
            name = "StarToggleButtonStarred",
            state =
                "StarToggleButton(isStarred=true): IconButton > Box > Icon exposing the " +
                    "'Remove from contacts' content description",
            tree = composeTestRule.onRoot().snapshotTree(),
        )
    }

    private fun assertSnapshotMatches(
        name: String,
        state: String,
        tree: String,
    ) {
        val dir = semanticsDir()
        dir.mkdirs()
        val file = File(dir, "$name.txt")
        val expected = "# State: $state\n\n$tree\n"
        if (!file.exists() || file.readText() == "") {
            file.writeText(expected)
            fail(
                "Recorded a new semantics snapshot for '$name' at ${file.path}. " +
                    "Review the recorded tree for the meaningful nodes (texts, content " +
                    "descriptions, states), commit it, and re-run to assert stability.",
            )
        }
        val golden = file.readText()
        if (golden != expected) {
            fail(
                "Semantics snapshot for '$name' no longer matches the committed golden.\n" +
                    "--- committed ---\n$golden\n--- this run ---\n$expected",
            )
        }
    }

    private fun semanticsDir(): File {
        val cwd = File(System.getProperty("user.dir"))
        val moduleRelative = File(cwd, "src/test/resources/semantics")
        val repoRelative = File(cwd, "app/src/test/resources/semantics")
        return when {
            moduleRelative.isDirectory -> moduleRelative
            repoRelative.isDirectory -> repoRelative
            else -> moduleRelative
        }
    }
}
