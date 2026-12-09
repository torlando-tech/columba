package network.columba.app.rns.backend.kt

import network.columba.app.rns.api.model.InterfaceConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * `NativeInterfaceFactory.syncInterfaces` restarts a running interface only when
 * its config signature changed, because the diff-based sync otherwise never
 * re-applies an edit to an already-running object (issue #1169 / PR #1188 P1).
 * A TCP client's KISS framing selects the packet codec at construction, so a
 * framing flip MUST change the signature; forgetting it silently drops the
 * toggle until the app restarts (PR #1226 P1).
 */
class NativeInterfaceFactorySignatureTest {
    @Test
    fun `endpoint and credential edits change the TCP client signature`() {
        // TCPClientInterface bakes the host/port pair in at construction and
        // derives the IFAC netname/netkey from networkName/passphrase, so those
        // edits must restart the running interface too (greptile P1 on #1283).
        assertNotEquals(
            NativeInterfaceFactory.configSignatureOf(tcpClient("full", kissFraming = true)),
            NativeInterfaceFactory.configSignatureOf(tcpClient("full", kissFraming = true, host = "10.0.0.9")),
        )
        assertNotEquals(
            NativeInterfaceFactory.configSignatureOf(tcpClient("full", kissFraming = true)),
            NativeInterfaceFactory.configSignatureOf(tcpClient("full", kissFraming = true, port = 4243)),
        )
        assertNotEquals(
            NativeInterfaceFactory.configSignatureOf(tcpClient("full", kissFraming = true)),
            NativeInterfaceFactory.configSignatureOf(
                tcpClient("full", kissFraming = true, networkName = "columba", passphrase = "s3cret"),
            ),
        )
    }

    private fun tcpClient(
        mode: String,
        kissFraming: Boolean,
        fixedMtu: Int? = null,
        host: String = "127.0.0.1",
        port: Int = 4242,
        networkName: String? = null,
        passphrase: String? = null,
    ) = InterfaceConfig.TCPClient(
        name = "tcp-test",
        enabled = true,
        targetHost = host,
        targetPort = port,
        mode = mode,
        kissFraming = kissFraming,
        fixedMtu = fixedMtu,
        networkName = networkName,
        passphrase = passphrase,
    )

    @Test
    fun `pinned MTU edit changes the TCP client signature`() {
        // fixed_mtu is baked into TCPClientInterface.hwMtu at construction, so
        // a saved MTU edit must restart the running interface.
        assertNotEquals(
            NativeInterfaceFactory.configSignatureOf(tcpClient("full", kissFraming = true, fixedMtu = 500)),
            NativeInterfaceFactory.configSignatureOf(tcpClient("full", kissFraming = true, fixedMtu = 512)),
        )
        assertNotEquals(
            NativeInterfaceFactory.configSignatureOf(tcpClient("full", kissFraming = true)),
            NativeInterfaceFactory.configSignatureOf(tcpClient("full", kissFraming = true, fixedMtu = 500)),
        )
    }

    @Test
    fun `unchanged pinned MTU yields a stable signature`() {
        assertEquals(
            NativeInterfaceFactory.configSignatureOf(tcpClient("full", kissFraming = true, fixedMtu = 500)),
            NativeInterfaceFactory.configSignatureOf(tcpClient("full", kissFraming = true, fixedMtu = 500)),
        )
    }

    @Test
    fun `kiss framing flip changes the TCP client signature`() {
        assertNotEquals(
            NativeInterfaceFactory.configSignatureOf(tcpClient("full", kissFraming = false)),
            NativeInterfaceFactory.configSignatureOf(tcpClient("full", kissFraming = true)),
        )
    }

    @Test
    fun `mode edit changes the TCP client signature`() {
        assertNotEquals(
            NativeInterfaceFactory.configSignatureOf(tcpClient("full", kissFraming = true)),
            NativeInterfaceFactory.configSignatureOf(tcpClient("gateway", kissFraming = true)),
        )
    }

    @Test
    fun `unchanged TCP client config yields a stable signature`() {
        assertEquals(
            NativeInterfaceFactory.configSignatureOf(tcpClient("roaming", kissFraming = false)),
            NativeInterfaceFactory.configSignatureOf(tcpClient("roaming", kissFraming = false)),
        )
    }

    @Test
    fun `mode edit changes the signature for every other interface type`() {
        val configs =
            listOf(
                InterfaceConfig.AutoInterface(name = "auto", enabled = true, mode = "full"),
                InterfaceConfig.TCPServer(name = "server", enabled = true, mode = "full"),
                InterfaceConfig.UDP(name = "udp", enabled = true, mode = "full"),
                InterfaceConfig.RNode(name = "rnode", enabled = true, mode = "full"),
            )

        for (config in configs) {
            val edited =
                when (config) {
                    is InterfaceConfig.AutoInterface -> config.copy(mode = "boundary")
                    is InterfaceConfig.TCPServer -> config.copy(mode = "boundary")
                    is InterfaceConfig.UDP -> config.copy(mode = "boundary")
                    is InterfaceConfig.RNode -> config.copy(mode = "boundary")
                    is InterfaceConfig.TCPClient,
                    is InterfaceConfig.AndroidBLE,
                    -> error("not built in this list")
                }
            assertNotEquals(
                "mode edit must restart ${config.name}",
                NativeInterfaceFactory.configSignatureOf(config),
                NativeInterfaceFactory.configSignatureOf(edited),
            )
        }
    }

    @Test
    fun `kiss framing is not part of the signature for non-TCP interfaces`() {
        // Only a TCP client bakes framing into the running object; the helper must
        // not invent a framing axis for the others.
        val udp = InterfaceConfig.UDP(name = "udp", enabled = true, mode = "full")
        assertEquals(udp.mode, NativeInterfaceFactory.configSignatureOf(udp))
    }

    private fun rnode(
        txPower: Int = 7,
        connectionMode: String = "ble",
        targetDeviceName: String = "AA:BB:CC:DD:EE:FF",
    ) = InterfaceConfig.RNode(
        name = "rnode",
        enabled = true,
        mode = "full",
        connectionMode = connectionMode,
        targetDeviceName = targetDeviceName,
        frequency = 915000000,
        bandwidth = 125000,
        txPower = txPower,
        spreadingFactor = 7,
        codingRate = 5,
    )

    @Test
    fun `TX power edit changes the RNode signature`() {
        // The RNodeInterface constructor takes txPower, so a live edit is only
        // applied by restarting the interface — the signature must force that
        // (issue #1255: a 1 dBm setting was dropped as an unchanged config).
        assertNotEquals(
            NativeInterfaceFactory.configSignatureOf(rnode(txPower = 1)),
            NativeInterfaceFactory.configSignatureOf(rnode(txPower = 17)),
        )
    }

    @Test
    fun `RNode endpoint edit changes the signature`() {
        assertNotEquals(
            NativeInterfaceFactory.configSignatureOf(rnode()),
            NativeInterfaceFactory.configSignatureOf(
                rnode(connectionMode = "tcp", targetDeviceName = "").copy(tcpHost = "10.0.0.5"),
            ),
        )
    }
}
