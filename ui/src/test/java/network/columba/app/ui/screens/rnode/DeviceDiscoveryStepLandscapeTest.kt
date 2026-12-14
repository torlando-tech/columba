package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.RNodeConnectionType
import network.columba.app.viewmodel.RNodeWizardState
import network.columba.app.ui.screens.rnode.RNodeWizardActions
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C of the UI extraction harness for [DeviceDiscoveryStep] in short landscape
 * (`w800dp-h400dp`), the other condition the release checklist names
 * (`.scratch/ui-extraction-harness/plan-harness.md` §6.6).
 *
 * The RNode wizard is reached on a phone turned sideways on a desk while a cable is being plugged
 * in, and this step cannot scroll: what fits inside the wizard's frame is all a user gets. Rendered
 * through [WizardFrame], so the title bar and bottom bar are subtracted from the 400dp window the
 * same way [RNodeWizardScreen] subtracts them, leaving the step 352dp less the bars.
 *
 * What this pins is the transport chooser - label and the three chips, which is the step's own
 * decision point and the only way off the transport the user is on. The WiFi/TCP form's
 * "Test Connection" button is deliberately **not** asserted: with production unmodified it does not
 * fit this frame at all - measured as `Rect.fromLTRB(0.0, 0.0, 0.0, 0.0)` in the framed
 * `800dp x 352dp` window at font scale 1, i.e. the button is not merely below the fold but measured
 * against zero height, because nothing here scrolls and the bars leave the form less than it needs.
 * The honest assertion today would be that the primary action is unreachable, so the gap is recorded
 * instead in `.scratch/ui-extraction-harness/findings/harness-wave2-device-discovery-step-fontscale-unreachable-action.md`,
 * which names the fix (a scroll container) the `:ui` extraction should carry; that write-up is also
 * where the assertion to add back here lives once it does.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1: text measurement, and therefore what overflows a short
 * landscape window, is unobservable under Robolectric's legacy text stubs.
 */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp", sdk = [34], application = Application::class)
class DeviceDiscoveryStepLandscapeTest {
    private var lastRenderedState = RNodeWizardState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun transportChoiceReachable_inShortLandscape() {
        val viewModel = mockk<RNodeWizardActions>()
        lastRenderedState = RNodeWizardState(connectionType = RNodeConnectionType.TCP_WIFI)
        every { viewModel.startDeviceScan() } just Runs
        composeTestRule.setContent { WizardFrame(lastRenderedState, viewModel) }
        composeTestRule.waitForIdle()

        assertWithinWindow(composeTestRule.onNodeWithText("Connection Method"))

        for (chip in TRANSPORT_CHIPS) {
            val chipNode = composeTestRule.onNodeWithText(chip)
            assertWithinWindow(chipNode)
            chipNode.assertHeightIsAtLeast(MIN_ACTION_HEIGHT)
        }
    }

    private companion object {
        val MIN_ACTION_HEIGHT = 24.dp

        val TRANSPORT_CHIPS = listOf("Bluetooth", "WiFi / TCP", "USB")
    }
}
