package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.ColumbaTheme
import network.columba.app.util.CrashReport
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp-xhdpi")
class CrashReportDialogProbe3Test {
    private val composeRule = createComposeRule()

    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(RegisterComponentActivityRule()).around(composeRule)

    private val file = File("/tmp/probe135p3.txt")

    private fun line(s: String) = file.appendText("$s\n")

    @Test
    fun probe() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        file.writeText("")
        val res = ApplicationProvider.getApplicationContext<Application>().resources
        val report =
            CrashReport(
                timestamp = 1705591935000L,
                exceptionClass = "java.lang.NullPointerException",
                message = "Attempt to invoke method on null object",
                stackTrace = "x",
                logsAtCrash = null,
            )
        composeRule.setContent {
            ColumbaTheme {
                CrashReportDialog(crashReport = report, onDismiss = {}, onReportBug = {})
            }
        }
        composeRule.waitForIdle()
        val apology = res.getString(R.string.settings_crash_message)
        listOf(false, true).forEach { unmerged ->
            val roots = composeRule.onAllNodes(isRoot(), useUnmergedTree = unmerged)
            roots.fetchSemanticsNodes().forEachIndexed { ri, root ->
                line("=== ${if (unmerged) "unmerged" else "merged"} root#$ri selfPx=${root.boundsInRoot}")
                walk(root, 0)
            }
        }
        val matcher = hasText(apology, substring = false)
        val matches = composeRule.onAllNodes(matcher).fetchSemanticsNodes().size
        line("MATCH exact=$matches apology=${apology.replace("\n", "\\n")}")
        runCatching {
            val node = composeRule.onNode(matcher)
            line("MATCH clippedDp=${node.getBoundsInRoot()} unclippedDp=${node.getUnclippedBoundsInRoot()}")
            line("MATCH semPx=${node.fetchSemanticsNode().boundsInRoot}")
        }.onFailure { line("MATCH err=${it.message}") }
        val partial = composeRule.onAllNodes(hasText(apology.take(20), substring = true))
        line("MATCH partialCount=${partial.fetchSemanticsNodes().size}")
        (0 until partial.fetchSemanticsNodes().size).forEach { i ->
            val n = composeRule.onAllNodes(hasText(apology.take(20), substring = true))
            runCatching { line("PARTIAL#$i clippedDp=${n[i].getBoundsInRoot()} unclippedDp=${n[i].getUnclippedBoundsInRoot()}") }
        }
    }

    private fun walk(
        node: SemanticsNode,
        depth: Int,
    ) {
        val texts =
            if (node.config.contains(SemanticsProperties.Text)) {
                node.config[SemanticsProperties.Text].map { it.toString() }
            } else {
                emptyList()
            }
        val role = if (node.config.contains(SemanticsProperties.Role)) node.config[SemanticsProperties.Role].toString() else ""
        val keys = node.config.keys.map { it.name }.sorted()
        line(
            "  ".repeat(depth) + "b=${node.boundsInRoot} role=$role keys=${keys.filter { it in setOf("OnClick", "Role", "Text", "ToggleableState") }} " +
                "text=${texts.joinToString("|").take(60)}",
        )
        node.children.forEach { walk(it, depth + 1) }
    }
}
