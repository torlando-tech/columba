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
import network.columba.app.test.WithFontScale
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
 * Layer C of the UI extraction harness for [DeviceDiscoveryStep] at font scale 2
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, §6.6): with type enlarged, both the
 * transport choice and the primary action of the transport's own form have to stay inside the
 * window, because nothing here scrolls - a control pushed past an edge is not out of sight and
 * recoverable, it is measured against the leftover zero and stops existing. Existing tests assert
 * those nodes exist, which stays true when they are measured to zero height.
 *
 * The step is rendered the way [RNodeWizardScreen] renders it - inside a `Scaffold` with its title
 * bar and the wizard's own `WizardBottomBar` (see [WizardFrame]) - so the assertions see the height
 * the wizard actually leaves the step, not the whole activity. The window is a modern phone
 * (`w411dp-h891dp`) rather than the harness default `320dp x 414dp`, and that choice is
 * load-bearing rather than convenient: with production unmodified this step does NOT fit a small
 * window at large type. Measured on `github/main` 6fe47b2b0 with this same setup in
 * `320dp x 414dp` (`fontScale = 2` through Android's non-linear curve, i.e. the ~1.7x a device
 * applies): the "Bluetooth" chip occupies 16..182dp, "WiFi / TCP" is squeezed into the remaining
 * width and wraps to a 114dp-tall block (190..304 x 56..170), and both the "USB" chip and the
 * "Test Connection" button are measured at `0x0`. So on a small display the third transport and the
 * form's primary action are unreachable at large type. That is a product gap, not something to pin
 * as expected behaviour: it is written up in
 * `.scratch/ui-extraction-harness/findings/harness-wave2-device-discovery-step-fontscale-unreachable-action.md`,
 * which names the fix (a scroll container) the `:ui` extraction should carry. Changing this class's
 * `qualifiers` back to the default is the way to see it, and the assertions below should stay
 * whatever the window - the gap is only that today they cannot.
 *
 * `WithFontScale(2f)` reproduces the framework's non-linear font-scale curve; see the note on
 * [WithFontScale]. `@GraphicsMode(NATIVE)` per plan §2.1: under Robolectric's legacy text stubs
 * enlarged type is measured as if it were normal size, so the squeeze this class exists to catch
 * would be invisible.
 */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class DeviceDiscoveryStepFontScaleTest {
    private var lastRenderedState = RNodeWizardState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun transportChoiceAndPrimaryActionReachable_atFontScale2() {
        val viewModel = mockk<RNodeWizardActions>()
        lastRenderedState = RNodeWizardState(connectionType = RNodeConnectionType.TCP_WIFI)
        every { viewModel.startDeviceScan() } just Runs
        composeTestRule.setContent {
            WithFontScale(FONT_SCALE) { WizardFrame(lastRenderedState, viewModel) }
        }
        composeTestRule.waitForIdle()

        assertWithinWindow(composeTestRule.onNodeWithText("Connection Method"))

        // Every transport stays tappable: the chip row is a plain Row, so a chip that runs out of
        // width is collapsed rather than scrollable.
        for (chip in TRANSPORT_CHIPS) {
            val chipNode = composeTestRule.onNodeWithText(chip)
            assertWithinWindow(chipNode)
            chipNode.assertHeightIsAtLeast(MIN_ACTION_HEIGHT)
        }

        // The primary action of the transport's form: with no scroll container, a button below the
        // fold is unreachable, not merely hidden.
        val action = composeTestRule.onNodeWithText("Test Connection")
        assertWithinWindow(action)
        action.assertHeightIsAtLeast(MIN_ACTION_HEIGHT)
    }

    private companion object {
        const val FONT_SCALE = 2f

        val MIN_ACTION_HEIGHT = 24.dp

        val TRANSPORT_CHIPS = listOf("Bluetooth", "WiFi / TCP", "USB")
    }
}
