package network.columba.app

/**
 * What an attached USB device positively turned out to be.
 *
 * [NOT_A_SERIAL_DEVICE] exists so automatic navigation can never fall through to the
 * "unconfigured RNode" action screen merely because no configured interface matched.
 */
internal enum class UsbAttachmentKind {
    /** Positive evidence of a serial interface, but no configured RNode or Pyxis identity. */
    UNCONFIGURED_SERIAL_DEVICE,

    /** A saved RNode interface matches this device. */
    CONFIGURED_RNODE,

    /** A Pyxis board was positively detected. */
    PYXIS,

    /** No positive evidence that this is a serial device; it is not ours to configure. */
    NOT_A_SERIAL_DEVICE,
}

/**
 * Decide what an attached device is from positive evidence only.
 *
 * Serial-device evidence is checked first so a VID/PID collision with a configured RNode
 * cannot promote a mass-storage, CDC-Ethernet or vendor-specific device into the RNode flow.
 */
internal fun classifyUsbAttachmentKind(
    isSerialDevice: Boolean,
    pyxisDetected: Boolean,
    configuredRNodeMatched: Boolean,
): UsbAttachmentKind =
    when {
        !isSerialDevice -> UsbAttachmentKind.NOT_A_SERIAL_DEVICE
        configuredRNodeMatched -> UsbAttachmentKind.CONFIGURED_RNODE
        pyxisDetected -> UsbAttachmentKind.PYXIS
        else -> UsbAttachmentKind.UNCONFIGURED_SERIAL_DEVICE
    }
