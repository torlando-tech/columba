package network.columba.app.rns.backend.py

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PythonPathSnapshotTest {
    @Test
    fun `owner path projection preserves partial rows`() {
        val snapshot =
            parsePathTableSnapshot(
                """{"paths":[{"hash":"64657374696e6174696f6e","hops":3,"interface":"wlan0"},{"hash":"7061727469616c","hops":null,"interface":null}]}""",
            )!!

        assertNull(snapshot.error)
        assertEquals(2, snapshot.entries.size)
        assertEquals("64657374696e6174696f6e", snapshot.entries[0].hash)
        assertEquals(3, snapshot.entries[0].hops)
        assertEquals("wlan0", snapshot.entries[0].interfaceName)
        assertNull(snapshot.entries[1].hops)
        assertNull(snapshot.entries[1].interfaceName)
    }

    @Test
    fun `next hop and transport projections distinguish absence from failure`() {
        assertEquals("wlan0", parseNextHopSnapshot("""{"name":"wlan0"}""")?.name)
        assertNull(parseNextHopSnapshot("""{"name":null}""")?.name)
        assertEquals(
            "Reticulum next-hop lookup unavailable",
            parseNextHopSnapshot("""{"error":"Reticulum next-hop lookup unavailable"}""")?.error,
        )
        assertEquals(false, parseTransportEnabledSnapshot("""{"transport_enabled":false}"""))
        assertNull(parseTransportEnabledSnapshot("""{"error":"unavailable"}"""))
    }

    @Test
    fun `path table failure is not an empty successful table`() {
        val snapshot = parsePathTableSnapshot("""{"error":"owner unavailable"}""")!!

        assertTrue(snapshot.entries.isEmpty())
        assertEquals("owner unavailable", snapshot.error)
    }

    @Test
    fun `transport diagnostics preserve owner counts and reject failures`() {
        val snapshot =
            parseTransportDiagnosticsSnapshot(
                """{"path_table_size":2,"announce_table_size":3,"link_table_size":4}""",
            )!!

        assertEquals(2, snapshot.pathTableSize)
        assertEquals(3, snapshot.announceTableSize)
        assertEquals(4, snapshot.linkTableSize)
        assertNull(parseTransportDiagnosticsSnapshot("""{"error":"owner unavailable"}"""))
        assertNull(parseTransportDiagnosticsSnapshot("""{"path_table_size":2}"""))
    }
}
