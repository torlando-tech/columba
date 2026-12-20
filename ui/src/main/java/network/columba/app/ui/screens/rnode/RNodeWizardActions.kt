package network.columba.app.ui.screens.rnode

import network.columba.app.data.model.BluetoothType
import network.columba.app.data.model.CommunitySlot
import network.columba.app.data.model.DiscoveredRNode
import network.columba.app.data.model.DiscoveredUsbDevice
import network.columba.app.data.model.FrequencyRegion
import network.columba.app.data.model.ModemPreset
import network.columba.app.data.model.RNodeRegionalPreset
import network.columba.app.viewmodel.RegionLimits
import network.columba.app.viewmodel.RNodeConnectionType
import network.columba.app.viewmodel.UiMessage
import network.columba.app.viewmodel.WizardStep

/**
 * The steps-facing seam of [network.columba.app.viewmodel.RNodeWizardViewModel]: the query and
 * effect surface the wizard screen and its steps render from. Implemented by the ViewModel
 * (which stays in :app, together with the BLE/USB scanning machinery); tests substitute
 * fakes/mocks.
 */
@Suppress("TooManyFunctions") // mirrors the ViewModel's full public surface, one member per effect
interface RNodeWizardActions {
    /** Whether BLE permissions are already granted (checked before auto-starting a scan). */
    fun blePermissionsGranted(): Boolean

    // ========== INITIALIZATION ==========
    fun loadExistingConfig(
        interfaceId: Long,
        repairPairing: Boolean = false,
    )

    fun setInitialRadioParams(
        frequency: Long?,
        bandwidth: Int?,
        spreadingFactor: Int?,
        codingRate: Int?,
    )

    fun applyPendingParams()

    // ========== NAVIGATION ==========
    fun goToStep(step: WizardStep)

    fun goToNextStep()

    fun goToPreviousStep()

    fun consumeSaveSuccess()

    fun canProceed(): Boolean

    // ========== FREQUENCY SLOTS ==========
    fun getNumSlots(): Int

    fun getFrequencyForSlot(slot: Int): Long

    fun getCommunitySlots(): List<CommunitySlot>

    fun selectSlot(slot: Int)

    fun selectPresetFrequency(preset: RNodeRegionalPreset)

    fun getPopularPresetsForRegion(): List<RNodeRegionalPreset>

    // ========== DEVICE DISCOVERY ==========
    fun startDeviceScan()

    fun setDeviceType(
        device: DiscoveredRNode,
        type: BluetoothType,
    )

    fun cancelReconnectScan()

    fun selectDevice(device: DiscoveredRNode)

    fun isCompanionDeviceAvailable(): Boolean

    fun requestDeviceAssociation(
        device: DiscoveredRNode,
        onFallback: () -> Unit,
    )

    fun onAssociationIntentLaunched()

    fun onAssociationCancelled()

    fun clearAssociationError()

    fun showManualEntry()

    fun hideManualEntry()

    fun updateManualDeviceName(name: String)

    fun updateManualBluetoothType(type: BluetoothType)

    fun setConnectionType(type: RNodeConnectionType)

    fun updateTcpHost(host: String)

    fun updateTcpPort(port: String)

    fun validateTcpConnection()

    fun scanUsbDevices()

    fun selectUsbDevice(device: DiscoveredUsbDevice)

    fun requestUsbPermission(device: DiscoveredUsbDevice)

    fun preselectUsbDevice(
        deviceId: Int,
        vendorId: Int,
        productId: Int,
        deviceName: String,
    )

    fun enterUsbBluetoothPairingMode()

    fun exitUsbBluetoothPairingMode()

    fun clearUsbError()

    fun updateManualPinInput(pin: String)

    fun submitManualPin()

    fun cancelManualPinEntry()

    fun startUsbAssistedPairing()

    fun initiateBluetoothPairing(device: DiscoveredRNode)

    fun clearPairingError()

    fun retryPairing()

    // ========== REGION SELECTION ==========
    fun updateSearchQuery(query: String)

    fun selectCountry(country: String?)

    fun selectPreset(preset: RNodeRegionalPreset)

    fun enableCustomMode()

    fun selectFrequencyRegion(region: FrequencyRegion)

    fun getFrequencyRegions(): List<FrequencyRegion>

    fun getRegionLimits(): RegionLimits?

    fun togglePopularPresets()

    // ========== MODEM PRESET ==========
    fun selectModemPreset(preset: ModemPreset)

    fun getModemPresets(): List<ModemPreset>

    fun getFilteredCountries(): List<String>

    fun getPresetsForSelectedCountry(): List<RNodeRegionalPreset>

    // ========== REVIEW & CONFIGURE ==========
    fun updateInterfaceName(name: String)

    fun updateFrequency(value: String)

    fun updateBandwidth(value: String)

    fun updateSpreadingFactor(value: String)

    fun updateCodingRate(value: String)

    fun updateTxPower(value: String)

    fun updateStAlock(value: String)

    fun updateLtAlock(value: String)

    fun updateInterfaceMode(mode: String)

    fun toggleAdvancedSettings()

    fun updateEnableFramebuffer(enabled: Boolean)

    fun updateNetworkName(value: String)

    fun updatePassphrase(value: String)

    fun togglePassphraseVisible()

    fun updateNetworkRestriction(value: String)

    fun saveConfiguration()

    fun clearSaveError()

    fun clearTransportConfigError()

    fun enableTransportMode()

    fun applyTransportMode()

    fun getEffectiveDeviceName(): UiMessage

    fun getConnectionTypeString(): UiMessage

    fun isTcpMode(): Boolean

    fun isUsbMode(): Boolean
}
