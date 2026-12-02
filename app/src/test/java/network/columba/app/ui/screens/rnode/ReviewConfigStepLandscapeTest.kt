package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.model.BluetoothType
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.RNodeConnectionType
import network.columba.app.viewmodel.RNodeWizardState
import network.columba.app.viewmodel.RNodeWizardViewModel
import network.columba.app.viewmodel.UiMessage
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [ReviewConfigStep] (issue 063): in a
 * 640x320 window the device summary (primary information) is inside the
 * harness window at rest and the last content row (framebuffer toggle label,
 * advanced section expanded) reaches it through the page's own vertical
 * scroll. The short-screen *device* shape is pinned with the class-level
 * qualifier per `ComposeUiHarness.withWindowHeightDp`'s Robolectric caveat.
 * `@GraphicsMode(NATIVE)` gives real text measurement — the legacy renderer
 * stubs glyph widths, so wrapped text would occupy the wrong space.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewConfigStepLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun shortLandscape_keepsPageScrollableToToggle() {
        val viewModel = mockk<RNodeWizardViewModel>()
        every { viewModel.state } returns
            MutableStateFlow(RNodeWizardState(showAdvancedSettings = true))
        every { viewModel.isTcpMode() } returns false
        every { viewModel.isUsbMode() } returns false
        every { viewModel.getEffectiveDeviceName() } returns UiMessage.Raw("RNode 1234")
        every { viewModel.getEffectiveBluetoothType() } returns BluetoothType.BLE
        every { viewModel.getConnectionTypeString() } returns
            UiMessage.Text(R.string.rnode_wizard_conn_bt_le)
        every { viewModel.getRegionLimits() } returns null
        composeRule.setContent {
            withWindowHeightDp(320) {
                ReviewConfigStep(viewModel = viewModel)
            }
        }
        composeRule.waitForIdle()

        val device = composeRule.onNodeWithText("Device")
        assertWithinWindow(device)

        val toggle = composeRule.onNodeWithText("Display Logo on RNode")
        toggle.performScrollTo()
        assertWithinWindow(toggle)
    }
}
