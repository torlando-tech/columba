package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.model.BluetoothType
import network.columba.app.data.model.DiscoveredRNode
import network.columba.app.data.model.FrequencyRegion
import network.columba.app.data.model.ModemPreset
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.RNodeConnectionType
import network.columba.app.viewmodel.RNodeWizardState
import network.columba.app.viewmodel.RNodeWizardViewModel
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * UI tests for ReviewConfigStep.
 * Tests display of device info, region settings, duty cycle warnings, and advanced settings.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReviewConfigStepTest {
    private var lastRenderedState = RNodeWizardState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private val testFrequencyRegion =
        FrequencyRegion(
            id = "us_915",
            name = "US / Americas (915 MHz)",
            frequencyStart = 902_000_000,
            frequencyEnd = 928_000_000,
            maxTxPower = 30,
            defaultTxPower = 17,
            dutyCycle = 100,
            descriptionRes = R.string.region_desc_us_915,
        )

    private val restrictedRegion =
        FrequencyRegion(
            id = "eu_868_m",
            name = "Europe 868 MHz (1%)",
            frequencyStart = 868_000_000,
            frequencyEnd = 868_600_000,
            maxTxPower = 14,
            defaultTxPower = 14,
            dutyCycle = 1,
            descriptionRes = R.string.region_desc_eu_868_m,
        )

    private val testDevice =
        DiscoveredRNode(
            name = "RNode 1234",
            address = "AA:BB:CC:DD:EE:FF",
            type = BluetoothType.BLE,
            rssi = -65,
            isPaired = true,
        )

    @Test
    fun tcpMode_showsWifiIcon() {
        // Given
        val mockViewModel = mockk<RNodeWizardViewModel>()
        val state =
            RNodeWizardState(
                connectionType = RNodeConnectionType.TCP_WIFI,
                tcpHost = "10.0.0.1",
            )
        lastRenderedState = state
        every { mockViewModel.isTcpMode() } returns true
        every { mockViewModel.isUsbMode() } returns false
        every { mockViewModel.getEffectiveDeviceName() } returns UiMessage.Raw("10.0.0.1")
        every { mockViewModel.getEffectiveBluetoothType() } returns null
        every { mockViewModel.getConnectionTypeString() } returns UiMessage.Text(R.string.rnode_wizard_conn_tcp)
        every { mockViewModel.getRegionLimits() } returns null

        // When
        composeTestRule.setContent {
            ReviewConfigStep(state = lastRenderedState, actions = mockViewModel)
        }

        // Then - WiFi icon should be displayed
        composeTestRule.onNodeWithText("Connection").assertIsDisplayed()
        composeTestRule.onNodeWithText("WiFi / TCP").assertIsDisplayed()
    }

    @Test
    fun bluetoothMode_showsBluetoothIcon() {
        // Given
        val mockViewModel = mockk<RNodeWizardViewModel>()
        val state =
            RNodeWizardState(
                connectionType = RNodeConnectionType.BLUETOOTH,
                selectedDevice = testDevice,
            )
        lastRenderedState = state
        every { mockViewModel.isTcpMode() } returns false
        every { mockViewModel.isUsbMode() } returns false
        every { mockViewModel.getEffectiveDeviceName() } returns UiMessage.Raw("RNode 1234")
        every { mockViewModel.getEffectiveBluetoothType() } returns BluetoothType.BLE
        every { mockViewModel.getConnectionTypeString() } returns UiMessage.Text(R.string.rnode_wizard_conn_bt_le)
        every { mockViewModel.getRegionLimits() } returns null

        // When
        composeTestRule.setContent {
            ReviewConfigStep(state = lastRenderedState, actions = mockViewModel)
        }

        // Then - Bluetooth type should be displayed
        composeTestRule.onNodeWithText("Device").assertIsDisplayed()
        composeTestRule.onNodeWithText("Bluetooth LE").assertIsDisplayed()
    }

    @Test
    fun showsCorrectDeviceName_fromViewModel() {
        // Given
        val mockViewModel = mockk<RNodeWizardViewModel>()
        val state =
            RNodeWizardState(
                connectionType = RNodeConnectionType.BLUETOOTH,
                selectedDevice = testDevice,
            )
        lastRenderedState = state
        every { mockViewModel.isTcpMode() } returns false
        every { mockViewModel.isUsbMode() } returns false
        every { mockViewModel.getEffectiveDeviceName() } returns UiMessage.Raw("RNode 1234")
        every { mockViewModel.getEffectiveBluetoothType() } returns BluetoothType.BLE
        every { mockViewModel.getConnectionTypeString() } returns UiMessage.Text(R.string.rnode_wizard_conn_bt_le)
        every { mockViewModel.getRegionLimits() } returns null

        // When
        composeTestRule.setContent {
            ReviewConfigStep(state = lastRenderedState, actions = mockViewModel)
        }

        // Then - device name should be displayed
        composeTestRule.onNodeWithText("RNode 1234").assertIsDisplayed()
    }

    @Test
    fun showsFrequencyRegionCard_whenNotCustomMode() {
        // Given
        val mockViewModel = mockk<RNodeWizardViewModel>()
        val state =
            RNodeWizardState(
                connectionType = RNodeConnectionType.BLUETOOTH,
                selectedDevice = testDevice,
                isCustomMode = false,
                selectedFrequencyRegion = testFrequencyRegion,
                selectedModemPreset = ModemPreset.LONG_FAST,
                selectedSlot = 20,
            )
        lastRenderedState = state
        every { mockViewModel.isTcpMode() } returns false
        every { mockViewModel.isUsbMode() } returns false
        every { mockViewModel.getEffectiveDeviceName() } returns UiMessage.Raw("RNode 1234")
        every { mockViewModel.getEffectiveBluetoothType() } returns BluetoothType.BLE
        every { mockViewModel.getConnectionTypeString() } returns UiMessage.Text(R.string.rnode_wizard_conn_bt_le)
        every { mockViewModel.getFrequencyForSlot(20) } returns 914875000L
        every { mockViewModel.getRegionLimits() } returns null

        // When
        composeTestRule.setContent {
            ReviewConfigStep(state = lastRenderedState, actions = mockViewModel)
        }

        // Then - frequency region card should be displayed
        composeTestRule.onNodeWithText("Frequency Region").assertIsDisplayed()
        composeTestRule.onNodeWithText("US / Americas (915 MHz)").assertIsDisplayed()
        composeTestRule.onNodeWithText("30 dBm max", substring = true).assertIsDisplayed()
    }

    @Test
    fun hidesRegionCard_inCustomMode() {
        // Given
        val mockViewModel = mockk<RNodeWizardViewModel>()
        val state =
            RNodeWizardState(
                connectionType = RNodeConnectionType.BLUETOOTH,
                selectedDevice = testDevice,
                isCustomMode = true,
                selectedFrequencyRegion = testFrequencyRegion,
            )
        lastRenderedState = state
        every { mockViewModel.isTcpMode() } returns false
        every { mockViewModel.isUsbMode() } returns false
        every { mockViewModel.getEffectiveDeviceName() } returns UiMessage.Raw("RNode 1234")
        every { mockViewModel.getEffectiveBluetoothType() } returns BluetoothType.BLE
        every { mockViewModel.getConnectionTypeString() } returns UiMessage.Text(R.string.rnode_wizard_conn_bt_le)
        every { mockViewModel.getRegionLimits() } returns null

        // When
        composeTestRule.setContent {
            ReviewConfigStep(state = lastRenderedState, actions = mockViewModel)
        }

        // Then - frequency region card should NOT be displayed
        composeTestRule.onNodeWithText("Frequency Region").assertDoesNotExist()
    }

    @Test
    fun showsDutyCycleWarning_forRestrictedRegions() {
        // Given
        val mockViewModel = mockk<RNodeWizardViewModel>()
        val state =
            RNodeWizardState(
                connectionType = RNodeConnectionType.BLUETOOTH,
                selectedDevice = testDevice,
                isCustomMode = false,
                selectedFrequencyRegion = restrictedRegion,
                selectedModemPreset = ModemPreset.LONG_FAST,
                selectedSlot = 1,
            )
        lastRenderedState = state
        every { mockViewModel.isTcpMode() } returns false
        every { mockViewModel.isUsbMode() } returns false
        every { mockViewModel.getEffectiveDeviceName() } returns UiMessage.Raw("RNode 1234")
        every { mockViewModel.getEffectiveBluetoothType() } returns BluetoothType.BLE
        every { mockViewModel.getConnectionTypeString() } returns UiMessage.Text(R.string.rnode_wizard_conn_bt_le)
        every { mockViewModel.getFrequencyForSlot(1) } returns 868125000L
        every { mockViewModel.getRegionLimits() } returns null

        // When
        composeTestRule.setContent {
            ReviewConfigStep(state = lastRenderedState, actions = mockViewModel)
        }

        // Then - duty cycle warning should be displayed (scroll to ensure visible)
        composeTestRule.onNode(hasText("Duty Cycle Limit: 1%")).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun advancedSettingsButton_togglesVisibility() {
        // Given
        var toggleCalled = false
        val mockViewModel = mockk<RNodeWizardViewModel>()
        val state =
            RNodeWizardState(
                connectionType = RNodeConnectionType.BLUETOOTH,
                selectedDevice = testDevice,
                showAdvancedSettings = false,
            )
        lastRenderedState = state
        every { mockViewModel.isTcpMode() } returns false
        every { mockViewModel.isUsbMode() } returns false
        every { mockViewModel.getEffectiveDeviceName() } returns UiMessage.Raw("RNode 1234")
        every { mockViewModel.getEffectiveBluetoothType() } returns BluetoothType.BLE
        every { mockViewModel.getConnectionTypeString() } returns UiMessage.Text(R.string.rnode_wizard_conn_bt_le)
        every { mockViewModel.getRegionLimits() } returns null
        every { mockViewModel.toggleAdvancedSettings() } answers { toggleCalled = true }

        // When
        composeTestRule.setContent {
            ReviewConfigStep(state = lastRenderedState, actions = mockViewModel)
        }

        // Scroll to and click the Advanced Settings button
        composeTestRule.onNode(hasText("Advanced Settings")).performScrollTo().performClick()

        // Then - should call toggleAdvancedSettings
        assertTrue("toggleAdvancedSettings should be called when button is clicked", toggleCalled)
        verify(exactly = 1) { mockViewModel.toggleAdvancedSettings() }
    }

    @Test
    fun interfaceModeSelector_showsDropdownOnClick() {
        // Given
        val mockViewModel = mockk<RNodeWizardViewModel>()
        val state =
            RNodeWizardState(
                connectionType = RNodeConnectionType.BLUETOOTH,
                selectedDevice = testDevice,
                showAdvancedSettings = true,
                interfaceMode = "full",
            )
        lastRenderedState = state
        every { mockViewModel.isTcpMode() } returns false
        every { mockViewModel.isUsbMode() } returns false
        every { mockViewModel.getEffectiveDeviceName() } returns UiMessage.Raw("RNode 1234")
        every { mockViewModel.getEffectiveBluetoothType() } returns BluetoothType.BLE
        every { mockViewModel.getConnectionTypeString() } returns UiMessage.Text(R.string.rnode_wizard_conn_bt_le)
        every { mockViewModel.getRegionLimits() } returns null

        // When
        composeTestRule.setContent {
            ReviewConfigStep(state = lastRenderedState, actions = mockViewModel)
        }

        // Scroll to and click on the interface mode dropdown
        composeTestRule.onNode(hasText("Full (all features enabled)")).performScrollTo().performClick()

        // Then - dropdown menu items should be visible (options derive from the
        // shared InterfaceMode enum, so the RNode wizard now offers every mode,
        // including `internal`, via the same component as the interface dialog).
        composeTestRule.onNodeWithText("Gateway (path discovery for others)").assertIsDisplayed()
        composeTestRule.onNodeWithText("Access Point (quiet unless active)").assertIsDisplayed()
        composeTestRule.onNodeWithText("Roaming (mobile relative to others)").assertIsDisplayed()
        composeTestRule.onNodeWithText("Boundary").assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Internal (don\u2019t re-broadcast announces from boundaries)")
            .assertIsDisplayed()
    }

    @Test
    fun interfaceModeSelector_showsPerModeDescription() {
        // Given
        val mockViewModel = mockk<RNodeWizardViewModel>()
        val state =
            RNodeWizardState(
                connectionType = RNodeConnectionType.BLUETOOTH,
                selectedDevice = testDevice,
                showAdvancedSettings = true,
                interfaceMode = "full",
            )
        lastRenderedState = state
        every { mockViewModel.isTcpMode() } returns false
        every { mockViewModel.isUsbMode() } returns false
        every { mockViewModel.getEffectiveDeviceName() } returns UiMessage.Raw("RNode 1234")
        every { mockViewModel.getEffectiveBluetoothType() } returns BluetoothType.BLE
        every { mockViewModel.getConnectionTypeString() } returns UiMessage.Text(R.string.rnode_wizard_conn_bt_le)
        every { mockViewModel.getRegionLimits() } returns null

        // When
        composeTestRule.setContent {
            ReviewConfigStep(state = lastRenderedState, actions = mockViewModel)
        }

        // Then - the shared selector shows a per-mode explanation beneath the field,
        // restoring the guidance the RNode wizard had before reusing the shared component.
        composeTestRule
            .onNodeWithText("Default mode with all interface features enabled.")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun interfaceModeSelector_showsUnknownImportedModeVerbatim() {
        // Given
        val mockViewModel = mockk<RNodeWizardViewModel>()
        val state =
            RNodeWizardState(
                connectionType = RNodeConnectionType.BLUETOOTH,
                selectedDevice = testDevice,
                showAdvancedSettings = true,
                interfaceMode = "pointtopoint",
            )
        lastRenderedState = state
        every { mockViewModel.isTcpMode() } returns false
        every { mockViewModel.isUsbMode() } returns false
        every { mockViewModel.getEffectiveDeviceName() } returns UiMessage.Raw("RNode 1234")
        every { mockViewModel.getEffectiveBluetoothType() } returns BluetoothType.BLE
        every { mockViewModel.getConnectionTypeString() } returns UiMessage.Text(R.string.rnode_wizard_conn_bt_le)
        every { mockViewModel.getRegionLimits() } returns null

        // When
        composeTestRule.setContent {
            ReviewConfigStep(state = lastRenderedState, actions = mockViewModel)
        }

        // Then - an imported mode outside InterfaceMode is shown verbatim (matching what
        // will be saved) and paired with a description that distinguishes it from "Full",
        // so a user is not misled into thinking the interface uses full mode.
        composeTestRule
            .onNodeWithText("pointtopoint")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Imported mode not recognized by this version.", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun usbConnection_showsUsbHeader() {
        // Given
        val mockViewModel = mockk<RNodeWizardViewModel>()
        val state =
            RNodeWizardState(
                connectionType = RNodeConnectionType.USB_SERIAL,
            )
        lastRenderedState = state
        every { mockViewModel.isTcpMode() } returns false
        every { mockViewModel.isUsbMode() } returns true
        every { mockViewModel.getEffectiveDeviceName() } returns UiMessage.Raw("/dev/ttyUSB0")
        every { mockViewModel.getEffectiveBluetoothType() } returns null
        every { mockViewModel.getConnectionTypeString() } returns UiMessage.Text(R.string.rnode_wizard_conn_usb)
        every { mockViewModel.getRegionLimits() } returns null

        // When
        composeTestRule.setContent {
            ReviewConfigStep(state = lastRenderedState, actions = mockViewModel)
        }

        // Then - the USB header replaces the Device/Connection ones
        composeTestRule.onNodeWithText("USB Device").assertIsDisplayed()
        composeTestRule.onNodeWithText("Device").assertDoesNotExist()
    }

    @Test
    fun nameErrorPublishedAfterRender_showsSupportingText() {
        // Given
        val mockViewModel = mockk<RNodeWizardViewModel>()
        val stateFlow = MutableStateFlow(RNodeWizardState())
        lastRenderedState = stateFlow.value
        every { mockViewModel.isTcpMode() } returns false
        every { mockViewModel.isUsbMode() } returns false
        every { mockViewModel.getEffectiveDeviceName() } returns UiMessage.Raw("RNode 1234")
        every { mockViewModel.getEffectiveBluetoothType() } returns BluetoothType.BLE
        every { mockViewModel.getConnectionTypeString() } returns UiMessage.Text(R.string.rnode_wizard_conn_bt_le)
        every { mockViewModel.getRegionLimits() } returns null

        composeTestRule.setContent {
            ReviewConfigStep(state = stateFlow.collectAsState().value, actions = mockViewModel)
        }

        // When - validation fails after the step is on screen
        stateFlow.value = RNodeWizardState(nameError = UiMessage.Raw("Interface name required"))

        // Then
        composeTestRule
            .onNodeWithText("Interface name required")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun frequencyErrorPublishedAfterRender_showsSupportingText() {
        // Given
        val mockViewModel = mockk<RNodeWizardViewModel>()
        val stateFlow = MutableStateFlow(RNodeWizardState(showAdvancedSettings = true))
        lastRenderedState = stateFlow.value
        every { mockViewModel.isTcpMode() } returns false
        every { mockViewModel.isUsbMode() } returns false
        every { mockViewModel.getEffectiveDeviceName() } returns UiMessage.Raw("RNode 1234")
        every { mockViewModel.getEffectiveBluetoothType() } returns BluetoothType.BLE
        every { mockViewModel.getConnectionTypeString() } returns UiMessage.Text(R.string.rnode_wizard_conn_bt_le)
        every { mockViewModel.getRegionLimits() } returns null

        composeTestRule.setContent {
            ReviewConfigStep(state = stateFlow.collectAsState().value, actions = mockViewModel)
        }

        // When
        stateFlow.value =
            RNodeWizardState(
                showAdvancedSettings = true,
                frequencyError = UiMessage.Raw("Must be 902-928 MHz"),
            )

        // Then
        composeTestRule
            .onNodeWithText("Must be 902-928 MHz")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun interfaceNameInput_callsUpdateAndRendersPublishedState() {
        // Given
        val mockViewModel = mockk<RNodeWizardViewModel>()
        val stateFlow = MutableStateFlow(RNodeWizardState())
        lastRenderedState = stateFlow.value
        every { mockViewModel.isTcpMode() } returns false
        every { mockViewModel.isUsbMode() } returns false
        every { mockViewModel.getEffectiveDeviceName() } returns UiMessage.Raw("RNode 1234")
        every { mockViewModel.getEffectiveBluetoothType() } returns BluetoothType.BLE
        every { mockViewModel.getConnectionTypeString() } returns UiMessage.Text(R.string.rnode_wizard_conn_bt_le)
        every { mockViewModel.getRegionLimits() } returns null
        every { mockViewModel.updateInterfaceName(any()) } just Runs

        composeTestRule.setContent {
            ReviewConfigStep(state = stateFlow.collectAsState().value, actions = mockViewModel)
        }

        // When
        composeTestRule.onNodeWithText("Interface Name").performTextClearance()

        // Then - the callback fires with the cleared value, and a later
        // published name renders back into the field (controlled input)
        verify(exactly = 1) { mockViewModel.updateInterfaceName("") }
        stateFlow.value = RNodeWizardState(interfaceName = "portal")
        composeTestRule.onNodeWithText("portal").assertIsDisplayed()
    }

    @Test
    fun framebufferSwitchOff_callsUpdate() {
        // Given
        val mockViewModel = mockk<RNodeWizardViewModel>()
        val state =
            RNodeWizardState(
                showAdvancedSettings = true,
                enableFramebuffer = true,
            )
        lastRenderedState = state
        every { mockViewModel.isTcpMode() } returns false
        every { mockViewModel.isUsbMode() } returns false
        every { mockViewModel.getEffectiveDeviceName() } returns UiMessage.Raw("RNode 1234")
        every { mockViewModel.getEffectiveBluetoothType() } returns BluetoothType.BLE
        every { mockViewModel.getConnectionTypeString() } returns UiMessage.Text(R.string.rnode_wizard_conn_bt_le)
        every { mockViewModel.getRegionLimits() } returns null
        every { mockViewModel.updateEnableFramebuffer(any()) } just Runs

        composeTestRule.setContent {
            ReviewConfigStep(state = lastRenderedState, actions = mockViewModel)
        }

        // When
        composeTestRule
            .onNode(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
            .performScrollTo()
            .performClick()

        // Then
        verify(exactly = 1) { mockViewModel.updateEnableFramebuffer(false) }
        composeTestRule
            .onNodeWithText("Display Logo on RNode")
            .performScrollTo()
            .assertIsDisplayed()
    }
}
