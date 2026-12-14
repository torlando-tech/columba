package network.columba.app.ui.screens.flasher

import android.net.Uri
import network.columba.app.rns.host.usb.UsbDeviceInfo

/**
 * The screen-facing seam of [network.columba.app.viewmodel.PyxisUpdaterViewModel]: everything
 * [PyxisUpdaterScreen] renders from state plus every effect it can trigger. Implemented by
 * the ViewModel (which stays in :app); tests substitute fakes/mocks.
 */
interface PyxisActions {
    fun refreshDevices()

    fun selectDeviceById(deviceId: Int)

    fun selectDevice(device: UsbDeviceInfo)

    fun loadPackage(uri: Uri)

    fun canFlash(): Boolean

    fun startFlash()

    fun clearFlashError()
}
