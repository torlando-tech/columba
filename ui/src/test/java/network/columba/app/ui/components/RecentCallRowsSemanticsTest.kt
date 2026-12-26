package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.ui.R
import network.columba.app.viewmodel.NewCallRecentDestination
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
 * Layer A (semantics snapshot) for [RecentCallRows]: the Recent header and the
 * clickable peer-search-style redial rows as committed text.
 *
 * [RecentCallRowsTest] pins the selection callback; this pins the accessibility
 * tree so a lost header, label, or click action surfaces as a snapshot diff.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RecentCallRowsSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val firstDestination =
        NewCallRecentDestination(
            hash = "a1b2c3d4e5f60718293a4b5c6d7e8f90",
            label = "Relay Alpha",
        )

    private val secondDestination =
        NewCallRecentDestination(
            hash = "b1c2d3e4f5061728394a5b6c7d8e9f01",
            label = "Relay Beta",
        )

    @Test
    fun twoRecentDestinations_recordsSemanticsTree() {
        composeRule.setContent {
            MaterialTheme {
                RecentCallRows(
                    destinations = listOf(firstDestination, secondDestination),
                    onSelect = {},
                )
            }
        }
        composeRule.waitForIdle()
        val tree = composeRule.onRoot().snapshotTree()

        val context = ApplicationProvider.getApplicationContext<Application>()
        assertTrue(
            "Recent header missing from semantics tree:\n$tree",
            tree.contains("Text = '[${context.getString(R.string.new_call_recent)}]'"),
        )
        assertTrue(
            "First recent destination missing from semantics tree:\n$tree",
            tree.contains("Text = '[${firstDestination.label}]'"),
        )
        assertTrue(
            "Second recent destination missing from semantics tree:\n$tree",
            tree.contains("Text = '[${secondDestination.label}]'"),
        )
        assertEquals(
            "Two recent destinations must expose two click actions:\n$tree",
            2,
            occurrences(tree, "OnClick"),
        )

        assertSnapshotMatches(
            name = "RecentCallRows",
            state = "two recent destinations: Recent header and two clickable redial rows",
            tree = tree,
        )
    }

    private fun assertSnapshotMatches(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
        val rendered = "# State: $state\n\n${tree.trimEnd()}\n"
        if (recordRequested()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered, Charsets.UTF_8)
            return
        }
        assertTrue(
            "Semantics snapshot '${file.path}' is missing. Re-run with -PrecordTexts to record it.",
            file.exists(),
        )
        val recorded = file.readText(Charsets.UTF_8)
        assertTrue("Semantics snapshot '$name' is blank; it characterizes nothing.", recorded.isNotBlank())
        assertEquals(
            "Semantics tree drifted from snapshot '$name' — re-record only when the shape change is intentional.",
            recorded.trim(),
            rendered.trim(),
        )
    }

    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    private fun occurrences(
        tree: String,
        token: String,
    ): Int = Regex("\\b${Regex.escape(token)}\\b").findAll(tree).count()

    /** `ui/src/test/resources/semantics`, resolved from either the module or the repo root. */
    private fun semanticsDir(): File {
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return it }
        var dir = cwd
        while (!File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile ?: break
        }
        return File(dir, "ui/src/test/resources/semantics")
    }
}
