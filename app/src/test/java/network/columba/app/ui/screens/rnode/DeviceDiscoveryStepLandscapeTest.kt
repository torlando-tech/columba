package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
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
import network.columba.app.viewmodel.RNodeWizardViewModel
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
 * in, and this step cannot scroll: the transport chips and the bottom-most row - "Test Connection"
 * on the TCP form - must fit the reduced height as they stand. Existing tests only ever assert that
 * those nodes exist, which is true whether or not the user can touch them.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1: text measurement, and therefore what overflows a short
 * landscape window, is unobservable under Robolectric's legacy text stubs.
 */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp", sdk = [34], application = Application::class)
class DeviceDiscoveryStepLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun transportChoiceAndPrimaryActionReachable_inShortLandscape() {
        val viewModel = mockk<RNodeWizardViewModel>()
        every { viewModel.state } returns
            MutableStateFlow(RNodeWizardState(connectionType = RNodeConnectionType.TCP_WIFI))
        every { viewModel.startDeviceScan() } just Runs
        composeTestRule.setContent { DeviceDiscoveryStep(viewModel = viewModel) }
        composeTestRule.waitForIdle()

        for (chip in TRANSPORT_CHIPS) {
            val chipNode = composeTestRule.onNodeWithText(chip)
            assertWithinWindow(chipNode)
            chipNode.assertHeightIsAtLeast(MIN_ACTION_HEIGHT)
        }

        val primaryAction = composeTestRule.onNodeWithText("Test Connection")
        assertWithinWindow(primaryAction)
        primaryAction.assertHeightIsAtLeast(MIN_ACTION_HEIGHT)
    }

    private companion object {
        val MIN_ACTION_HEIGHT = 24.dp

        val TRANSPORT_CHIPS = listOf("Bluetooth", "WiFi / TCP", "USB")
    }
}
