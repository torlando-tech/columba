package network.columba.app.rns.host.usb

import android.hardware.usb.UsbConstants

/**
 * CDC communications subclass 0x02 (Abstract Control Model). A device exposing a
 * class 0x02/subclass 0x02 interface is a serial port by construction.
 *
 * `UsbConstants` does not expose a named constant for this subclass on all API levels.
 */
internal const val USB_CDC_SUBCLASS_ACM = 0x02

/**
 * True only for a CDC-ACM communications interface.
 *
 * Mass storage (class 0x08), CDC Ethernet (class 0x02, other subclasses) and
 * vendor-specific 0xFF interfaces are deliberately rejected.
 */
internal fun isCdcAcmSerialInterface(
    interfaceClass: Int,
    interfaceSubclass: Int,
): Boolean = interfaceClass == UsbConstants.USB_CLASS_COMM && interfaceSubclass == USB_CDC_SUBCLASS_ACM
