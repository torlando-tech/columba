package network.columba.app.viewmodel

import android.net.Uri
import network.columba.app.rns.host.flasher.FlashText
import network.columba.app.rns.host.usb.UsbDeviceInfo

data class PyxisUpdaterUiState(
    val connectedDevices: List<UsbDeviceInfo> = emptyList(),
    val selectedDevice: UsbDeviceInfo? = null,
    val isRefreshingDevices: Boolean = false,
    val permissionPending: Boolean = false,
    val permissionError: String? = null,
    val packageUri: Uri? = null,
    val packageName: String? = null,
    val packageVersion: String? = null,
    val firmwareSize: Int? = null,
    val packageError: String? = null,
    val isLoadingPackage: Boolean = false,
    val isFlashing: Boolean = false,
    val flashProgress: Int = 0,
    val flashMessage: FlashText? = null,
    val flashSucceeded: Boolean = false,
    val flashError: FlashText? = null,
)
