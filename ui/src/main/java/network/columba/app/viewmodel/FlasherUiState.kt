package network.columba.app.viewmodel

import android.net.Uri
import network.columba.app.rns.host.flasher.FlashText
import network.columba.app.rns.host.flasher.FirmwarePackage
import network.columba.app.rns.host.flasher.FirmwareSource
import network.columba.app.rns.host.flasher.FrequencyBand
import network.columba.app.rns.host.flasher.RNodeBoard
import network.columba.app.rns.host.flasher.RNodeDeviceInfo
import network.columba.app.rns.host.usb.UsbDeviceInfo

/**
 * Flasher wizard step enumeration.
 */
enum class FlasherStep {
    DEVICE_SELECTION,
    DEVICE_DETECTION,
    FIRMWARE_SELECTION,
    FLASH_PROGRESS,
    TNC_CONFIGURATION,
    COMPLETE,
}

/**
 * Result of a flash operation.
 */
sealed class FlashResult {
    data class Success(
        val deviceInfo: RNodeDeviceInfo?,
    ) : FlashResult()

    data class Failure(
        val error: FlashText,
    ) : FlashResult()

    data object Cancelled : FlashResult()
}

/**
 * State for the RNode flasher wizard UI.
 */
@androidx.compose.runtime.Immutable
data class FlasherUiState(
    // Wizard navigation
    val currentStep: FlasherStep = FlasherStep.DEVICE_SELECTION,
    // Step 1: Device Selection
    val connectedDevices: List<UsbDeviceInfo> = emptyList(),
    val selectedDevice: UsbDeviceInfo? = null,
    val isRefreshingDevices: Boolean = false,
    val permissionPending: Boolean = false,
    val permissionError: UiMessage? = null,
    // Step 2: Device Detection
    val isDetecting: Boolean = false,
    val detectedInfo: RNodeDeviceInfo? = null,
    val detectionError: FlashText? = null,
    val useManualBoardSelection: Boolean = false,
    // Step 3: Firmware Selection
    val availableFirmwareSources: List<FirmwareSource>? = null, // null = still loading
    val selectedFirmwareSource: FirmwareSource = FirmwareSource.Official,
    val customFirmwareUri: Uri? = null,
    val customFirmwareUrl: String = "",
    val selectedBoard: RNodeBoard? = null,
    val selectedBand: FrequencyBand = FrequencyBand.BAND_868_915,
    val bandExplicitlySelected: Boolean = false, // User must click a band chip
    val availableFirmware: List<FirmwarePackage> = emptyList(),
    val selectedFirmware: FirmwarePackage? = null,
    val availableVersions: List<String> = emptyList(),
    val selectedVersion: String? = null,
    val isDownloadingFirmware: Boolean = false,
    val downloadProgress: Int = 0,
    val downloadError: UiMessage? = null,
    // Step 4: Flash Progress
    val flashProgress: Int = 0,
    val flashMessage: FlashText? = null,
    val isFlashing: Boolean = false,
    val showCancelConfirmation: Boolean = false,
    // Step 4b: Waiting for manual reset (ESP32-S3 native USB)
    val needsManualReset: Boolean = false,
    val resetMessage: FlashText? = null,
    // Step 4c: Provisioning
    val isProvisioning: Boolean = false,
    val provisioningMessage: FlashText? = null,
    // Step 4d: TNC Configuration (microReticulum)
    val tncConfigOnly: Boolean = false, // standalone config mode (no flashing)
    val tncSelectedRegion: network.columba.app.data.model.FrequencyRegion? = null,
    val tncSelectedPreset: network.columba.app.data.model.ModemPreset = network.columba.app.data.model.ModemPreset.DEFAULT,
    val tncFrequencyMhz: String = "868.0",
    val tncBandwidthKhz: String = "125",
    val tncSpreadingFactor: String = "8",
    val tncCodingRate: String = "5",
    val tncTxPower: String = "17",
    val tncConfiguring: Boolean = false,
    val tncConfigError: FlashText? = null,
    val tncConfigComplete: Boolean = false, // signals standalone config finished
    // Step 5: Complete
    val flashResult: FlashResult? = null,
    // General state
    val isLoading: Boolean = false,
    val error: FlashText? = null,
)
