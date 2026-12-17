package network.columba.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbDeviceClassificationTest {
    @Test
    fun `positive Pyxis identity takes precedence`() {
        assertEquals(
            SharedEsp32S3FirmwareClassification.PYXIS,
            classifySharedEsp32S3Firmware(pyxisDetected = true, rnodeDetected = true),
        )
    }

    @Test
    fun `positive RNode protocol response identifies configured RNode`() {
        assertEquals(
            SharedEsp32S3FirmwareClassification.RNODE,
            classifySharedEsp32S3Firmware(pyxisDetected = false, rnodeDetected = true),
        )
    }

    @Test
    fun `no protocol identity remains inconclusive`() {
        assertEquals(
            SharedEsp32S3FirmwareClassification.INCONCLUSIVE,
            classifySharedEsp32S3Firmware(pyxisDetected = false, rnodeDetected = false),
        )
    }

    @Test
    fun `non serial device is never treated as an unconfigured RNode`() {
        assertEquals(
            UsbAttachmentKind.NOT_A_SERIAL_DEVICE,
            classifyUsbAttachmentKind(
                isSerialDevice = false,
                pyxisDetected = false,
                configuredRNodeMatched = false,
            ),
        )
    }

    @Test
    fun `non serial device stays unidentified even if VID and PID match a configured RNode`() {
        assertEquals(
            UsbAttachmentKind.NOT_A_SERIAL_DEVICE,
            classifyUsbAttachmentKind(
                isSerialDevice = false,
                pyxisDetected = false,
                configuredRNodeMatched = true,
            ),
        )
    }

    @Test
    fun `unconfigured serial device is offered the action screen`() {
        assertEquals(
            UsbAttachmentKind.UNCONFIGURED_SERIAL_DEVICE,
            classifyUsbAttachmentKind(
                isSerialDevice = true,
                pyxisDetected = false,
                configuredRNodeMatched = false,
            ),
        )
    }

    @Test
    fun `configured RNode match takes precedence over unconfigured serial device`() {
        assertEquals(
            UsbAttachmentKind.CONFIGURED_RNODE,
            classifyUsbAttachmentKind(
                isSerialDevice = true,
                pyxisDetected = false,
                configuredRNodeMatched = true,
            ),
        )
    }

    @Test
    fun `detected Pyxis board is identified`() {
        assertEquals(
            UsbAttachmentKind.PYXIS,
            classifyUsbAttachmentKind(
                isSerialDevice = true,
                pyxisDetected = true,
                configuredRNodeMatched = false,
            ),
        )
    }

    @Test
    fun `detach dismisses action screen for the same device`() {
        assertTrue(shouldDismissUsbAction("usb_device_action?usbDeviceId={usbDeviceId}", 42, 42))
    }

    @Test
    fun `detach does not dismiss unrelated routes or devices`() {
        assertFalse(shouldDismissUsbAction("chats", 42, 42))
        assertFalse(shouldDismissUsbAction("usb_device_action", 7, 42))
    }
}
