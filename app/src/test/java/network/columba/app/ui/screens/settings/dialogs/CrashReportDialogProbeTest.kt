package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.util.CrashReport
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CrashReportDialogProbeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val report =
        CrashReport(
            timestamp = 1705591935000L,
            exceptionClass = "java.lang.NullPointerException",
            message = "Attempt to invoke method on null object",
            stackTrace = "stack",
            logsAtCrash = null,
        )

    private fun dump(tag: String) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        val roots = composeRule.onAllNodes(isRoot())
        val nodes = roots.fetchSemanticsNodes()
        println("PROBE[$tag] roots=${nodes.size}")
        nodes.forEachIndexed { index, _ ->
            println("PROBE[$tag] ROOT#$index raw:")
            println(roots[index].printToString())
        }
        listOf("App Crashed", "Exception: NullPointerException", "Time: 2024-01-18 15:32:15", "Report Bug", "Dismiss")
            .forEach { label ->
                val found = composeRule.onAllNodes(androidx.compose.ui.test.hasText(label, substring = false))
                val count = found.fetchSemanticsNodes().size
                val boxes = (0 until count).map { found[it].getUnclippedBoundsInRoot() }
                println("PROBE[$tag] label='$label' count=$count boxes=$boxes")
            }
    }

    @Test
    fun probeDefault() {
        composeRule.setContent {
            CrashReportDialog(crashReport = report, onDismiss = {}, onReportBug = {})
        }
        composeRule.waitForIdle()
        dump("default")
    }

    @Test
    @Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp-xhdpi")
    fun probePortrait2x() {
        composeRule.setContent {
            WithFontScale(2f) {
                CrashReportDialog(crashReport = report, onDismiss = {}, onReportBug = {})
            }
        }
        composeRule.waitForIdle()
        dump("portrait2x")
    }

    @Test
    @Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp-xhdpi")
    fun probeLandscape() {
        composeRule.setContent {
            CrashReportDialog(crashReport = report, onDismiss = {}, onReportBug = {})
        }
        composeRule.waitForIdle()
        dump("landscape")
    }

    @Test
    @Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp-xhdpi")
    fun probeLandscapeNull() {
        composeRule.setContent {
            CrashReportDialog(
                crashReport = report.copy(message = null, exceptionClass = "IllegalStateException"),
                onDismiss = {},
                onReportBug = {},
            )
        }
        composeRule.waitForIdle()
        dump("landscapeNull")
    }
}
