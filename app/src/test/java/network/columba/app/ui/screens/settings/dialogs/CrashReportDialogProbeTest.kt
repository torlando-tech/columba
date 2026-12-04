package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import android.content.res.Configuration
import android.util.DisplayMetrics
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.printToString
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.util.CrashReport
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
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
        File("/tmp/probe135-$tag.txt").writeText("")
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        val res = ApplicationProvider.getApplicationContext<Application>().resources
        val file = File("/tmp/probe135-$tag.txt")
        val out: (String) -> Unit = { line -> file.appendText("$line\n") }
        out(
            "PROBE[$tag] density=${res.displayMetrics.density} scaledDensity=${res.displayMetrics.scaledDensity} " +
                "px=${res.displayMetrics.widthPixels}x${res.displayMetrics.heightPixels} " +
                "screenDp=${res.configuration.screenWidthDp}x${res.configuration.screenHeightDp} " +
                "fontScale=${res.configuration.fontScale}",
        )
        val roots = composeRule.onAllNodes(isRoot())
        val nodes = roots.fetchSemanticsNodes()
        out("PROBE[$tag] roots=${nodes.size}")
        nodes.forEachIndexed { index, node ->
            out("PROBE[$tag] ROOT#$index selfPx=${node.boundsInRoot}")
            out("PROBE[$tag] ROOT#$index raw:")
            out(roots[index].printToString())
            subtree(node).forEach { n ->
                val text =
                    if (n.config.contains(SemanticsProperties.Text)) {
                        n.config[SemanticsProperties.Text].joinToString("|") { it.toString() }
                    } else {
                        ""
                    }
                val role = if (n.config.contains(SemanticsProperties.Role)) n.config[SemanticsProperties.Role].toString() else ""
                out(
                    "NODE[$tag#$index] boundsPx=${n.boundsInRoot} boundsDp=${toDp(n.boundsInRoot)} " +
                        "shape=${n.config.contains(SemanticsProperties.Shape)} " +
                        "scroll=${n.config.contains(SemanticsProperties.VerticalScrollAxisRange)} " +
                        "role=$role text='${text.take(45)}'",
                )
            }
        }
        listOf(
            "App Crashed",
            "Exception: NullPointerException",
            "Time: 2024-01-18 15:32:15",
            "Report Bug",
            "Dismiss",
        ).forEach { label ->
            val found = composeRule.onAllNodes(hasText(label, substring = false))
            val count = found.fetchSemanticsNodes().size
            val boxes = (0 until count).map { found[it].getUnclippedBoundsInRoot() }
            out("PROBE[$tag] label='$label' count=$count boxes=$boxes")
        }
        val axes =
            composeRule
                .onAllNodes(hasText("App Crashed"))
                .fetchSemanticsNodes()
                .flatMap { subtree(it) }
                .filter { it.config.contains(SemanticsProperties.VerticalScrollAxisRange) }
                .map { it.config[SemanticsProperties.VerticalScrollAxisRange] }
                .map { "value=${it.value()} maxValue=${it.maxValue()}" }
        out("PROBE[$tag] scrollAxesInDialogSubtree=$axes")
        val clickables =
            composeRule
                .onAllNodes(isRoot())
                .fetchSemanticsNodes()
                .flatMap { subtree(it) }
                .filter { it.config.contains(SemanticsActions.OnClick) }
                .map { if (it.config.contains(SemanticsProperties.Text)) it.config[SemanticsProperties.Text].toString() else "<no-text>" }
        out("PROBE[$tag] clickableNodes=$clickables")
    }

    private fun density(): Float =
        androidx.test.core.app.ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

    private fun toDp(rect: androidx.compose.ui.geometry.Rect): String =
        "L${rect.left / density()} T${rect.top / density()} R${rect.right / density()} B${rect.bottom / density()}"

    private fun subtree(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap { subtree(it) }

    /** Deepest bottom edge over the node's own subtree, clipped bounds, px in its window's space. */
    private fun deepest(node: SemanticsNode): String {
        val bottoms = subtree(node).map { it.boundsInRoot.bottom }
        return "bottomMax=${bottoms.maxOrNull()} topMin=${subtree(node).minOf { it.boundsInRoot.top }}"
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
    @Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp-xhdpi")
    fun probePortraitFontScaleViaResources() {
        val res = ApplicationProvider.getApplicationContext<Application>().resources
        @Suppress("DEPRECATION")
        res.updateConfiguration(
            Configuration(res.configuration).apply { fontScale = 2f },
            DisplayMetrics().apply {
                setTo(res.displayMetrics)
                scaledDensity = density() * 2f
            },
        )
        composeRule.setContent {
            CrashReportDialog(crashReport = report, onDismiss = {}, onReportBug = {})
        }
        composeRule.waitForIdle()
        dump("portraitRes2x")
    }

    @Test
    @Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp-xhdpi")
    fun probeFrameAndDisplay() {
        composeRule.setContent {
            Box(modifier = Modifier.requiredSize(411.dp, 891.dp).testTag("columba-ui-harness-window")) {
                CrashReportDialog(crashReport = report, onDismiss = {}, onReportBug = {})
            }
        }
        composeRule.waitForIdle()
        dump("frame")
        val frame = composeRule.onNodeWithTag("columba-ui-harness-window").getUnclippedBoundsInRoot()
        val rootZero = composeRule.onAllNodes(isRoot())[0].getUnclippedBoundsInRoot()
        File("/tmp/probe135-frame.txt").appendText("FRAME frame=$frame root0=$rootZero\n")
    }

    @Test
    @Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp-xhdpi")
    fun probeTwoDialogsOneOneVsTwo() {
        composeRule.setContent {
            WithFontScale(1f) {
                CrashReportDialog(crashReport = report, onDismiss = {}, onReportBug = {})
            }
            WithFontScale(2f) {
                CrashReportDialog(crashReport = report.copy(exceptionClass = "pkg.Oops"), onDismiss = {}, onReportBug = {})
            }
        }
        composeRule.waitForIdle()
        val titles = composeRule.onAllNodes(hasText("App Crashed", substring = false))
        val n = titles.fetchSemanticsNodes().size
        val boxes = (0 until n).map { titles[it].getUnclippedBoundsInRoot() }.sortedBy { it.top }
        println("PROBE[twof] titles=${boxes.size} boxes=$boxes")
        boxes.forEachIndexed { i, b -> println("PROBE[twof] box$i h=${b.bottom - b.top} w=${b.right - b.left}") }
    }

    @Test
    fun probeDialogWindowDismiss() {
        var dismissed = false
        var reported = false
        composeRule.setContent {
            CrashReportDialog(crashReport = report, onDismiss = { dismissed = true }, onReportBug = { reported = true })
        }
        composeRule.waitForIdle()
        val dialog = ShadowDialog.getLatestDialog()
        println("PROBE[dismiss] dialog=$dialog")
        dialog?.onBackPressed()
        composeRule.waitForIdle()
        println("PROBE[dismiss] dismissed=$dismissed reported=$reported")
        assertTrue("probe ran", true)
    }
}
