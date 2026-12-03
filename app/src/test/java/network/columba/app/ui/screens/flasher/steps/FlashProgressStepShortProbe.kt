package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onAllNodesWithText
import network.columba.app.test.snapshotAllWindows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Throwaway measurement pass for the layer-C floors; deleted before the PR. Asserts nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlashProgressStepShortProbe : FlashProgressStepReachabilityFixture() {
    @Test
    fun short1xFlashing() {
        probe(640, 320, 1f, "flashing") { FlashingState() }
    }

    @Test
    fun short1xReset() {
        probe(640, 320, 1f, "manualReset") { ManualResetState() }
    }

    @Test
    fun short1xProvisioning() {
        probe(640, 320, 1f, "provisioning") { ProvisioningState() }
    }

    @Test
    fun short2xFlashing() {
        probe(640, 320, 2f, "flashing") { FlashingState() }
    }

    @Test
    fun short2xReset() {
        probe(640, 320, 2f, "manualReset") { ManualResetState() }
    }

    @Test
    fun short2xProvisioning() {
        probe(640, 320, 2f, "provisioning") { ProvisioningState() }
    }

    private fun probe(
        width: Int,
        height: Int,
        scale: Float,
        state: String,
        step: @Composable () -> Unit,
    ) {
        try {
            renderInWindow(width, height, scale, step)
        } catch (e: AssertionError) {
            println("MEASURE frame-rejected: ${e.message}")
        }
        println("MEASURE === $state scale=$scale in ${width}x$height")
        for (needle in FlashProgressStepPhoneProbe.NEEDLES) {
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
        println("TREE $state scale=$scale")
        println(composeRule.snapshotAllWindows())
    }

    private fun unclipped(node: SemanticsNodeInteraction): String =
        node.getUnclippedBoundsInRoot().let {
            "l${it.left.value} t${it.top.value} r${it.right.value} b${it.bottom.value} h${(it.bottom - it.top).value}"
        }
}
