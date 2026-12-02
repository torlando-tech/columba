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
import network.columba.app.test.WithFontScale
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
 * Layer C, font-scale variant for [ReviewConfigStep] (issue 063): at 2x font
 * in a phone-sized window the primary action (Advanced Settings button) stays
 * inside the harness window after scrolling, and the last content row (the
 * framebuffer toggle with its label, advanced section expanded) is reachable
 * and inside the harness window.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewConfigStepFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun largeFont_keepsAdvancedButtonAndToggleReachable() {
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
            WithFontScale(2f) {
                withWindowHeightDp(800) {
                    ReviewConfigStep(viewModel = viewModel)
                }
            }
        }
        composeRule.waitForIdle()

        val advanced = composeRule.onNodeWithText("Advanced Settings")
        advanced.performScrollTo()
        assertWithinWindow(advanced)

        val toggle = composeRule.onNodeWithText("Display Logo on RNode")
        toggle.performScrollTo()
        assertWithinWindow(toggle)
    }
}
