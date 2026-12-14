package network.columba.app.viewmodel

import android.content.IntentSender
import network.columba.app.data.model.BluetoothType
import network.columba.app.data.model.FrequencyRegion
import network.columba.app.data.model.ModemPreset
import network.columba.app.data.model.RNodeRegionalPreset
import network.columba.app.data.model.DiscoveredRNode
import network.columba.app.rns.api.model.NetworkRestriction

/**
 * Wizard step enumeration.
 */
enum class WizardStep {
    DEVICE_DISCOVERY,
    REGION_SELECTION,
    MODEM_PRESET,
    FREQUENCY_SLOT,
    REVIEW_CONFIGURE,
}

/**
 * Connection type for RNode devices.
 */
enum class RNodeConnectionType {
    BLUETOOTH, // Classic or BLE Bluetooth
    TCP_WIFI, // TCP over WiFi
    USB_SERIAL, // USB Serial (CDC-ACM, FTDI, CP210x, CH340, etc.)
}

/** Default interface name - used to detect if user has customized it */
const val DEFAULT_INTERFACE_NAME = "RNode LoRa"

/**
 * Regulatory limits for a frequency region.
 * Used to validate user input against regional regulations.
 */
data class RegionLimits(
    val maxTxPower: Int,
    val minFrequency: Long,
    val maxFrequency: Long,
    val dutyCycle: Int,
)

/**
 * Control-flow phase of USB-assisted Bluetooth pairing. The UI renders
 * [RNodeWizardState.usbPairingStatus]; comparisons check this phase instead
 * of the display text (i18n ticket 02).
 */
enum class UsbPairingPhase { AwaitingPin, Scanning, Pairing, Done, Failed }

/**
 * State for the RNode setup wizard.
 */
@androidx.compose.runtime.Immutable
data class RNodeWizardState(
    // Wizard navigation
    val currentStep: WizardStep = WizardStep.DEVICE_DISCOVERY,
    // Edit mode
    val editingInterfaceId: Long? = null,
    val isEditMode: Boolean = false,
    val isPairingRepairMode: Boolean = false,
    val pairingRepairDeviceName: String? = null,
    val pairingRepairDeviceAddress: String? = null,
    // Transport mode - sends TNC KISS commands instead of saving interface config
    val transportMode: Boolean = false,
    val transportConfiguring: Boolean = false,
    val transportConfigError: UiMessage? = null,
    // Step 1: Device Discovery
    val connectionType: RNodeConnectionType = RNodeConnectionType.BLUETOOTH,
    val isScanning: Boolean = false,
    val discoveredDevices: List<DiscoveredRNode> = emptyList(),
    val selectedDevice: DiscoveredRNode? = null,
    val scanError: UiMessage? = null,
    val showManualEntry: Boolean = false,
    val manualDeviceName: String = "",
    val manualDeviceNameError: UiMessage? = null,
    val manualDeviceNameWarning: UiMessage? = null,
    val manualBluetoothType: BluetoothType = BluetoothType.CLASSIC,
    val isPairingInProgress: Boolean = false,
    val pairingError: UiMessage? = null,
    val pairingTimeRemaining: Int = 0,
    val lastPairingDeviceAddress: String? = null,
    val isWaitingForReconnect: Boolean = false,
    val reconnectDeviceName: String? = null,
    // TCP/WiFi connection fields
    val tcpHost: String = "",
    val tcpPort: String = "7633",
    val isTcpValidating: Boolean = false,
    val tcpValidationSuccess: Boolean? = null,
    val tcpValidationError: UiMessage? = null,
    // USB Serial connection fields
    val usbDevices: List<network.columba.app.data.model.DiscoveredUsbDevice> = emptyList(),
    val selectedUsbDevice: network.columba.app.data.model.DiscoveredUsbDevice? = null,
    val isUsbScanning: Boolean = false,
    val usbScanError: UiMessage? = null,
    val isRequestingUsbPermission: Boolean = false,
    // Bluetooth pairing via USB mode
    val isUsbPairingMode: Boolean = false,
    val usbBluetoothPin: String? = null,
    val usbPairingStatus: UiMessage? = null,
    val usbPairingPhase: UsbPairingPhase? = null,
    val showManualPinEntry: Boolean = false,
    val manualPinInput: String = "",
    // USB-assisted Bluetooth pairing (from Bluetooth tab)
    val isUsbAssistedPairingActive: Boolean = false,
    val usbAssistedPairingDevices: List<network.columba.app.data.model.DiscoveredRNode> = emptyList(),
    val usbAssistedPairingPin: String? = null,
    // Companion Device Association (Android 12+)
    val isAssociating: Boolean = false,
    val pendingAssociationIntent: IntentSender? = null,
    val associationError: UiMessage? = null,
    // Step 2: Region/Frequency Selection
    val searchQuery: String = "",
    val selectedCountry: String? = null,
    // Legacy: popular local presets
    val selectedPreset: RNodeRegionalPreset? = null,
    // New: frequency band selection
    val selectedFrequencyRegion: FrequencyRegion? = null,
    val isCustomMode: Boolean = false,
    // Collapsible section for local presets
    val showPopularPresets: Boolean = false,
    // Step 3: Modem Preset Selection
    val selectedModemPreset: ModemPreset = ModemPreset.DEFAULT,
    // Step 4: Frequency Slot Selection
    // Default Meshtastic slot
    val selectedSlot: Int = 20,
    // Set when a preset is selected that doesn't align with slots
    val customFrequency: Long? = null,
    // The preset selected on slot page
    val selectedSlotPreset: RNodeRegionalPreset? = null,
    // Step 5: Review & Configure
    val interfaceName: String = DEFAULT_INTERFACE_NAME,
    // US default
    val frequency: String = "914875000",
    // Long Fast default
    val bandwidth: String = "250000",
    // Long Fast default
    val spreadingFactor: String = "11",
    // Long Fast default (4/5)
    val codingRate: String = "5",
    // Safe default for all devices
    val txPower: String = "17",
    val stAlock: String = "",
    val ltAlock: String = "",
    val interfaceMode: String = "boundary",
    val showAdvancedSettings: Boolean = false,
    // Display logo on RNode screen
    val enableFramebuffer: Boolean = true,
    // IFAC (Interface Access Code) authentication
    val networkName: String = "",
    val passphrase: String = "",
    val passphraseVisible: Boolean = false,
    // Network transport restriction (TCP-only field; ignored when connectionType != TCP_WIFI)
    val networkRestriction: String = NetworkRestriction.ANY.value,
    // Validation errors
    val nameError: UiMessage? = null,
    val frequencyError: UiMessage? = null,
    val bandwidthError: UiMessage? = null,
    val txPowerError: UiMessage? = null,
    val spreadingFactorError: UiMessage? = null,
    val codingRateError: UiMessage? = null,
    val stAlockError: UiMessage? = null,
    val ltAlockError: UiMessage? = null,
    // Regulatory warning
    val showRegulatoryWarning: Boolean = false,
    val regulatoryWarningMessage: UiMessage? = null,
    // Save state
    val isSaving: Boolean = false,
    val saveError: UiMessage? = null,
    val saveSuccess: Boolean = false,
    // Pending LoRa params from discovered interfaces (applied when reaching Review step)
    val pendingFrequency: Long? = null,
    val pendingBandwidth: Int? = null,
    val pendingSpreadingFactor: Int? = null,
    val pendingCodingRate: Int? = null,
    val hasPendingParams: Boolean = false,
    // Track if user skipped region selection (for back navigation)
    val skippedRegionSelection: Boolean = false,
) {
    /**
     * Returns the appropriate interface name for a device.
     * If user hasn't customized the name (still default), generates "RNode <identifier> <BLE|BT>".
     * Otherwise preserves the user's custom name.
     */
    fun defaultInterfaceNameFor(device: DiscoveredRNode): String =
        if (interfaceName == DEFAULT_INTERFACE_NAME) {
            val identifier =
                device.name
                    .removePrefix("RNode ")
                    .trim()
                    .ifEmpty { device.name }
            val suffix = if (device.type == BluetoothType.BLE) "BLE" else "BT"
            "RNode $identifier $suffix"
        } else {
            interfaceName
        }

    fun interfaceNameAfterSelecting(device: DiscoveredRNode): String =
        if (isPairingRepairMode) interfaceName else defaultInterfaceNameFor(device)
}
