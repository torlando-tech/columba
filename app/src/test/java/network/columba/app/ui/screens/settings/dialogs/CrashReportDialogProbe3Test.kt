package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onNode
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

    @Test
    fun probe() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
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
        val file = File("/tmp/probe135p3.txt")
        file.writeText("")
        val apology = res.getString(R.string.settings_crash_message)
        fun dump(
            label: String,
            unmerged: Boolean,
        ) {
            val roots = composeRule.onAllNodes(isRoot(), useUnmergedTree = unmerged)
            roots.fetchSemanticsNodes().forEachIndexed { ri, root ->
                file.appendText("=== $label root#$ri selfPx=${root.boundsInRoot}\n")
                walk(root, 0, label, unmerged)
            }
        }
        dump("merged", false)
        dump("unmerged", true)
        val matches = composeRule.onAllNodes(hasText(apology, substring = false)).fetchSemanticsNodes().size
        val partial = composeRule.onAllNodes(hasText(apology.take(24), substring = true)).fetchSemanticsNodes().size
        file.appendText("MATCH exact=$matches partial=$partial apology=${apology.replace("\n", "\\n")}\n")
        runCatching {
            val node = composeRule.onNode(hasText(apology, substring = false))
            file.appendText("MATCH clipped=${node.getSemanticsNode().boundsInRoot} unclipped=${node.getUnclippedBoundsInRoot()}\n")
        }.onFailure { file.appendText("MATCH err=${it.message}\n") }
    }

    private fun walk(
        node: SemanticsNode,
        depth: Int,
        label: String,
        unmerged: Boolean,
    ) {
        val texts = if (node.config.contains(SemanticsProperties.Text)) node.config[SemanticsProperties.Text].map { it.toString() } else emptyList()
        val role = if (node.config.contains(SemanticsProperties.Role)) node.config[SemanticsProperties.Role].toString() else ""
        val clickable = node.config.contains(SemanticsProperties.OnClick) || node.config.contains(SemanticsPropertiesOnClick)
        fileLine("  ".repeat(depth) + "b=${node.boundsInRoot} role=$role click=$clickable text=${texts.joinToString("|").take(70)}")
        node.children.forEach { walk(it, depth + 1, label, unmerged) }
    }

    private fun fileLine(line: String) {
        File("/tmp/probe135p3.txt").appendText(line + "\n")
    }
}

private val SemanticsPropertiesOnClick get() = SemanticsProperties.OnClick
