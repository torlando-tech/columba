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
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlashProgressStepPhoneProbe : FlashProgressStepReachabilityFixture() {
    @Test
    fun phone1xFlashing() {
        probe(411, 891, 1f, "flashing") { FlashingState() }
    }

    @Test
    fun phone1xReset() {
        probe(411, 891, 1f, "manualReset") { ManualResetState() }
    }

    @Test
    fun phone1xProvisioning() {
        probe(411, 891, 1f, "provisioning") { ProvisioningState() }
    }

    @Test
    fun phone2xFlashing() {
        probe(411, 891, 2f, "flashing") { FlashingState() }
    }

    @Test
    fun phone2xReset() {
        probe(411, 891, 2f, "manualReset") { ManualResetState() }
    }

    @Test
    fun phone2xProvisioning() {
        probe(411, 891, 2f, "provisioning") { ProvisioningState() }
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
        println("TREE $state scale=$scale")
        println(composeRule.snapshotAllWindows())
    }

    private fun unclipped(node: SemanticsNodeInteraction): String =
        node.getUnclippedBoundsInRoot().let {
            "l${it.left.value} t${it.top.value} r${it.right.value} b${it.bottom.value} h${(it.bottom - it.top).value}"
        }

    companion object {
        val NEEDLES =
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
