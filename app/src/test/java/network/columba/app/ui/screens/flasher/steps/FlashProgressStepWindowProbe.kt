package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.ui.semantics.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onAllNodesWithText
import network.columba.app.test.snapshotAllWindows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Throwaway measurement pass for the layer-C floors — prints the unclipped box of every row of every
 * branch in both frames the layer-C runners use, plus what the progress bar publishes. Deleted before
 * the PR; it asserts nothing on purpose.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlashProgressStepWindowProbe : FlashProgressStepReachabilityFixture() {
    @Test
    fun measureBothFrames() {
        for ((width, height) in listOf(411 to 891, 640 to 320)) {
            for (scale in floatArrayOf(1f, 2f)) {
                renderInWindow(width, height, scale) { FlashingState() }
                report("flashing", scale, width, height)
                renderInWindow(width, height, scale) { ManualResetState() }
                report("manualReset", scale, width, height)
                renderInWindow(width, height, scale) { ProvisioningState() }
                report("provisioning", scale, width, height)
            }
        }
    }

    private fun report(
        state: String,
        scale: Float,
        width: Int,
        height: Int,
    ) {
        println("MEASURE === $state scale=$scale in ${width}x$height")
        for (needle in NEEDLES) {
            val nodes = composeRule.onAllNodesWithText(needle, substring = false)
            val count = nodes.fetchSemanticsNodes().size
            val bounds = (0 until count).joinToString("; ") { unclipped(nodes[it]) }
            println("MEASURE   '$needle' count=$count $bounds")
        }
        val actions = composeRule.onAllNodes(hasClickAction())
        val actionCount = actions.fetchSemanticsNodes().size
        val actionLines =
            (0 until actionCount).joinToString("; ") { index ->
                val node = actions[index]
                val label =
                    node.fetchSemanticsNode("probe action").config[SemanticsProperties.Text].firstOrNull()?.text.orEmpty()
                "'$label'=${unclipped(node)}"
            }
        println("MEASURE   actions=$actionCount $actionLines")
        val bars = composeRule.onAllNodes(probeHasProgressBar)
        val barCount = bars.fetchSemanticsNodes().size
        val barLines =
            (0 until barCount).joinToString("; ") { index ->
                val config = bars[index].fetchSemanticsNode("probe bar").config
                val range = config[SemanticsProperties.ProgressBarRangeInfo]
                "$range@${unclipped(bars[index])}"
            }
        println("MEASURE   bars=$barCount $barLines")
        if (width == 411 && scale == 1f) {
            println("TREE $state")
            println(composeRule.snapshotAllWindows())
        }
    }

    private fun unclipped(node: SemanticsNodeInteraction): String =
        node.getUnclippedBoundsInRoot().let {
            "l${it.left.value} t${it.top.value} r${it.right.value} b${it.bottom.value} h${(it.bottom - it.top).value}"
        }

    companion object {
        private val NEEDLES =
            listOf(
                "Flashing Firmware",
                "45%",
                "Erasing application region",
                "Do not disconnect the device while flashing is in progress.",
                "Cancel",
                "Reset Required",
                "Flashing complete!",
                "Bootloader ready, waiting for the reset",
                "Press the RESET (RST) button on your device, then tap the button below to continue with provisioning.",
                "I've Reset the Device",
                "Provisioning Device",
                "Writing the identity keypair",
                "Setting up device identity and firmware verification. This may take a moment.",
            )
    }
}

private val probeHasProgressBar =
    SemanticsMatcher("has a progress bar range") { node: SemanticsNode ->
        node.config.contains(SemanticsProperties.ProgressBarRangeInfo)
    }
