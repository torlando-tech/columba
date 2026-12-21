package network.columba.app.rns.api.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReticulumConfigEquivalenceTest {
    private fun tcp(name: String, host: String, port: Int) =
        InterfaceConfig.TCPClient(name = name, targetHost = host, targetPort = port)

    private fun auto(port: Int? = null, dataPort: Int? = null) =
        InterfaceConfig.AutoInterface(
            name = "Auto Discovery",
            discoveryPort = port,
            dataPort = dataPort,
            networkRestriction = NetworkRestriction.WIFI_ONLY,
        )

    @Test
    fun `disabled rows are not part of the effective configured set`() {
        val config = ReticulumConfig(
            storagePath = "/tmp",
            enabledInterfaces = listOf(
                auto(),
                tcp("disabled", "127.0.0.1", 4242).copy(enabled = false),
            ),
        )
        val onlyEnabled = config.copy(enabledInterfaces = listOf(auto()))

        assertTrue(config.hasEquivalentInterfacesTo(onlyEnabled.effectiveConfiguredInterfaces()))
    }

    @Test
    fun `null AutoInterface ports equal their RNS defaults`() {
        val implicitConfig = ReticulumConfig(storagePath = "/tmp", enabledInterfaces = listOf(auto()))
        val explicitDefaults =
            ReticulumConfig(
                storagePath = "/tmp",
                enabledInterfaces = listOf(auto(port = 29716, dataPort = 42671)),
            )

        assertTrue(implicitConfig.hasEquivalentInterfacesTo(explicitDefaults.effectiveConfiguredInterfaces()))
    }

    @Test
    fun `same interface count with replaced endpoint is a mismatch`() {
        val a = ReticulumConfig(storagePath = "/tmp", enabledInterfaces = listOf(tcp("X", "127.0.0.1", 4242)))
        val b = ReticulumConfig(storagePath = "/tmp", enabledInterfaces = listOf(tcp("X", "127.0.0.1", 4243)))

        assertFalse(a.hasEquivalentInterfacesTo(b.effectiveConfiguredInterfaces()))
    }

    @Test
    fun `meaningful priority order is preserved`() {
        val x = tcp("X", "127.0.0.1", 4242)
        val y = tcp("Y", "127.0.0.1", 4243)
        val a = ReticulumConfig(storagePath = "/tmp", enabledInterfaces = listOf(x, y))
        val b = ReticulumConfig(storagePath = "/tmp", enabledInterfaces = listOf(y, x))

        assertFalse(a.hasEquivalentInterfacesTo(b.effectiveConfiguredInterfaces()))
    }

    @Test
    fun `network restriction and transient RNode handles are excluded`() {
        val base =
            InterfaceConfig.RNode(
                name = "radio",
                connectionMode = "usb",
                usbVendorId = 1,
                usbProductId = 2,
                usbDeviceId = 7,
                targetDeviceAddress = "AA:BB",
                networkRestriction = NetworkRestriction.WIFI_ONLY,
            )
        val observed =
            base.copy(
                usbDeviceId = 12,
                targetDeviceAddress = "CC:DD",
                networkRestriction = NetworkRestriction.CELLULAR_ONLY,
            )

        assertEquals(base.effectiveConfiguredCopyForTest(), observed.effectiveConfiguredCopyForTest())
    }

    @Test
    fun `meaningful RNode options still differ`() {
        val base = InterfaceConfig.RNode(name = "radio", frequency = 915000000)
        val changed = base.copy(frequency = 868000000)

        assertNotEquals(base.effectiveConfiguredCopyForTest(), changed.effectiveConfiguredCopyForTest())
    }

    private fun InterfaceConfig.effectiveConfiguredCopyForTest(): InterfaceConfig =
        ReticulumConfig(storagePath = "/tmp", enabledInterfaces = listOf(this))
            .effectiveConfiguredInterfaces()
            .single()
}
