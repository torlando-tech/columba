package network.columba.app.ui.screens.flasher

import android.net.Uri
import network.columba.app.data.model.FrequencyRegion
import network.columba.app.data.model.ModemPreset
import network.columba.app.rns.host.flasher.FirmwarePackage
import network.columba.app.rns.host.flasher.FirmwareSource
import network.columba.app.rns.host.flasher.FrequencyBand
import network.columba.app.rns.host.flasher.RNodeBoard
import network.columba.app.rns.host.usb.UsbDeviceInfo

/**
 * The screen-facing seam of [network.columba.app.viewmodel.FlasherViewModel]: everything
 * [RNodeFlasherScreen] renders from state plus every effect it can trigger. Implemented by
 * the ViewModel (which stays in :app); tests substitute fakes/mocks.
 */
@Suppress("TooManyFunctions") // mirrors the ViewModel's full public surface, one member per effect
interface FlasherActions {
    fun enableSkipDetectionMode()

    fun enableTncConfigOnlyMode()

    fun refreshDevices()

    fun selectDevice(device: UsbDeviceInfo)

    fun canProceedFromDeviceSelection(): Boolean

    fun canProceedFromDetection(): Boolean

    fun canProceedFromFirmwareSelection(): Boolean

    fun goToNextStep()

    fun goToPreviousStep()

    fun canGoBack(): Boolean

    fun enableManualBoardSelection()

    fun selectFirmwareSource(source: FirmwareSource)

    fun setCustomFirmwareUri(uri: Uri)

    fun setCustomFirmwareUrl(url: String)

    fun selectBoard(board: RNodeBoard)

    fun selectFrequencyBand(band: FrequencyBand)

    fun selectFirmware(firmware: FirmwarePackage)

    fun downloadFirmware(version: String)

    fun provisionOnly()

    fun showCancelConfirmation()

    fun hideCancelConfirmation()

    fun cancelFlash()

    fun onDeviceReset()

    fun selectTncRegion(region: FrequencyRegion)

    fun selectTncPreset(preset: ModemPreset)

    fun updateTncFrequency(value: String)

    fun updateTncBandwidth(value: String)

    fun updateTncSpreadingFactor(value: String)

    fun updateTncCodingRate(value: String)

    fun updateTncTxPower(value: String)

    fun applyTncConfiguration()

    fun skipTncConfiguration()

    fun flashAnother()

    fun clearError()
}
