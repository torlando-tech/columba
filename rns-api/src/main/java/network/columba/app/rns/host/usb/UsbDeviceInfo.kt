package network.columba.app.rns.host.usb

/**
 * Data class representing a USB device.
 */
data class UsbDeviceInfo(
    val deviceId: Int,
    val vendorId: Int,
    val productId: Int,
    val deviceName: String,
    val manufacturerName: String?,
    val productName: String?,
    val serialNumber: String?,
    val driverType: String,
)
