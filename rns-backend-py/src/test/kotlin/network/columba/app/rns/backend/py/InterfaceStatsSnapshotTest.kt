package network.columba.app.rns.backend.py

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InterfaceStatsSnapshotTest {
    @Test
    fun `returns traffic counters for configured interface from resilient snapshot`() {
        val interfaces =
            listOf(
                mapOf(
                    "name" to "mac",
                    "online" to true,
                    "rx_bytes" to 12_345L,
                    "tx_bytes" to 6_789L,
                ),
                mapOf(
                    "name" to "BLEPeerInterface[peer]",
                    "online" to true,
                    "rx_bytes" to 42L,
                    "tx_bytes" to 24L,
                ),
            )

        assertEquals(
            mapOf(
                "online" to true,
                "rxb" to 12_345L,
                "txb" to 6_789L,
            ),
            interfaceStatsFromSnapshot(interfaces, "mac"),
        )
    }

    @Test
    fun `returns null when configured interface is absent`() {
        assertNull(interfaceStatsFromSnapshot(emptyList(), "mac"))
    }

    @Test
    fun `targeted JSON matches normal interface with same shape as snapshot row`() {
        val json =
            """{"matches":[{"className":"TCPInterface","rawName":"mac","stats":{"online":true,"rxb":12345,"txb":6789}}]}"""
        val snapshotRow =
            mapOf("name" to "mac", "online" to true, "rx_bytes" to 12_345L, "tx_bytes" to 6_789L)

        assertEquals(
            interfaceStatsFromSnapshotRow(snapshotRow),
            targetedInterfaceStatsFromJson("mac", json),
        )
    }

    @Test
    fun `targeted parser defaults missing stats fields like snapshot rows`() {
        val json = """{"matches":[{"className":"TCPInterface","rawName":"mac","stats":{}}]}"""
        val snapshotRow = mapOf("name" to "mac")

        assertEquals(
            mapOf("online" to false, "rxb" to 0L, "txb" to 0L),
            targetedInterfaceStatsFromJson("mac", json),
        )
        assertEquals(
            mapOf("online" to false, "rxb" to 0L, "txb" to 0L),
            interfaceStatsFromSnapshot(listOf(snapshotRow), "mac"),
        )
    }

    @Test
    fun `targeted parser skips malformed candidates and takes the next valid duplicate`() {
        val json =
            """{"matches":[
                {"className":"TCPInterface","rawName":"mac"},
                {"className":"TCPInterface","rawName":"mac","stats":{"online":false,"rxb":321,"txb":654}},
                {"className":"TCPInterface","rawName":"mac","stats":{"online":true,"rxb":999,"txb":999}}
            ]}"""

        assertEquals(
            mapOf("online" to false, "rxb" to 321L, "txb" to 654L),
            targetedInterfaceStatsFromJson("mac", json),
        )
    }

    @Test
    fun `first duplicate label wins in both snapshot and targeted output`() {
        val interfaces =
            listOf(
                mapOf("name" to "dup", "online" to true, "rx_bytes" to 10L, "tx_bytes" to 20L),
                mapOf("name" to "dup", "online" to false, "rx_bytes" to 30L, "tx_bytes" to 40L),
            )
        val json =
            """{"matches":[
                {"className":"TCPInterface","rawName":"dup","stats":{"online":true,"rxb":10,"txb":20}},
                {"className":"TCPInterface","rawName":"dup","stats":{"online":false,"rxb":30,"txb":40}}
            ]}"""

        assertEquals(
            mapOf("online" to true, "rxb" to 10L, "txb" to 20L),
            interfaceStatsFromSnapshot(interfaces, "dup"),
        )
        assertEquals(
            interfaceStatsFromSnapshot(interfaces, "dup"),
            targetedInterfaceStatsFromJson("dup", json),
        )
    }

    @Test
    fun `local server alias resolves bind port and socket path like snapshot labels`() {
        val bindJson =
            """{"matches":[{"className":"LocalServerInterface","rawName":"Reticulum","bind_port":"4000","socket_path":null,"stats":{"online":true,"rxb":5,"txb":6}}]}"""
        val socketJson =
            """{"matches":[{"className":"LocalServerInterface","rawName":"Reticulum","bind_port":null,"socket_path":"\u0000rns/shared","stats":{"online":false,"rxb":7,"txb":8}}]}"""

        assertEquals(
            mapOf("online" to true, "rxb" to 5L, "txb" to 6L),
            targetedInterfaceStatsFromJson("Shared Instance @ TCP 4000", bindJson),
        )
        assertEquals(
            mapOf("online" to false, "rxb" to 7L, "txb" to 8L),
            targetedInterfaceStatsFromJson("Shared Instance @ unix:rns/shared", socketJson),
        )
    }

    @Test
    fun `local client alias resolves target endpoint and keeps ordering ambiguity`() {
        val clientJson =
            """{"matches":[{"className":"LocalClientInterface","rawName":"44910","target_ip":"127.0.0.1","target_port":"44911","stats":{"online":true,"rxb":11,"txb":12}}]}"""
        val ambiguousJson =
            """{"matches":[
                {"className":"LocalServerInterface","rawName":"Reticulum","bind_port":"4000","socket_path":null,"stats":{"online":true,"rxb":1,"txb":2}},
                {"className":"TCPInterface","rawName":"Shared Instance @ TCP 4000","stats":{"online":false,"rxb":3,"txb":4}}
            ]}"""
        val ambiguousSnapshot =
            listOf(
                mapOf("name" to "Shared Instance @ TCP 4000", "online" to true, "rx_bytes" to 1L, "tx_bytes" to 2L),
                mapOf("name" to "Shared Instance @ TCP 4000", "online" to false, "rx_bytes" to 3L, "tx_bytes" to 4L),
            )

        assertEquals(
            mapOf("online" to true, "rxb" to 11L, "txb" to 12L),
            targetedInterfaceStatsFromJson("Client @ 127.0.0.1:44911", clientJson),
        )
        assertEquals(
            mapOf("online" to true, "rxb" to 1L, "txb" to 2L),
            targetedInterfaceStatsFromJson("Shared Instance @ TCP 4000", ambiguousJson),
        )
        assertEquals(
            targetedInterfaceStatsFromJson("Shared Instance @ TCP 4000", ambiguousJson),
            interfaceStatsFromSnapshot(ambiguousSnapshot, "Shared Instance @ TCP 4000"),
        )
    }

    @Test
    fun `targeted RNS rates preserve measured zero and observation metadata`() {
        val json =
            """
            {
              "observed_at_ms": 1234,
              "source_scope": "shared_client",
              "matches": [{
                "className": "TCPInterface",
                "rawName": "owner",
                "hash": "owner-hash",
                "stats": {
                  "online": true,
                  "rxb": 4294967296,
                  "txb": 8589934592,
                  "rxs": 8000.0,
                  "txs": 0.0,
                  "rx_rate_available": true,
                  "tx_rate_available": false
                }
              }]
            }
            """.trimIndent()

        val expected =
            mapOf(
                "online" to true,
                "rxb" to 4_294_967_296L,
                "txb" to 8_589_934_592L,
                "rxs" to 8000.0,
                "txs" to 0.0,
                "rx_rate_available" to true,
                "tx_rate_available" to false,
                "observed_at_ms" to 1234L,
                "source_scope" to "shared_client",
                "hash" to "owner-hash",
            )
        val actual = targetedInterfaceStatsFromJson("owner", json)!!
        assertEquals(expected.keys, actual.keys)
        expected.forEach { (key, value) -> assertEquals(key, value, actual[key]) }
    }

    @Test
    fun `bulk RNS snapshot keeps parent identity and large counters`() {
        val json =
            """
            {
              "observed_at_ms": 1234,
              "source_scope": "embedded",
              "interfaces": [
                {
                  "hash": "parent-hash",
                  "name": "parent",
                  "short_name": "parent",
                  "type": "TCPInterface",
                  "interface_class": "TCPInterface",
                  "online": true,
                  "rx_bytes": 4294967296,
                  "tx_bytes": 8589934592,
                  "rxs": 8000.0,
                  "txs": 0.0,
                  "rx_rate_available": true,
                  "tx_rate_available": true,
                  "parent_name": ""
                },
                {
                  "hash": "child-hash",
                  "name": "child",
                  "short_name": "child",
                  "type": "BLEPeerInterface",
                  "online": true,
                  "rx_bytes": 30,
                  "tx_bytes": 40,
                  "rx_rate_available": false,
                  "tx_rate_available": false,
                  "parent_hash": "parent-hash",
                  "parent_name": "parent"
                }
              ]
            }
            """.trimIndent()

        val rows = interfaceStatsSnapshotFromJson(json)
        val parent = interfaceStatsFromSnapshot(rows, "parent")!!
        val child = interfaceStatsFromSnapshot(rows, "child")!!

        assertEquals(2, rows.size)
        assertEquals("TCPInterface", rows[0]["interface_class"])
        assertEquals(4_294_967_296L, parent["rxb"])
        assertEquals(8_589_934_592L, parent["txb"])
        assertEquals(8000.0, parent["rxs"])
        assertEquals(false, child["rx_rate_available"])
        assertEquals("parent-hash", child["parent_hash"])
        assertEquals("parent", rows[1]["parent_name"])
        assertEquals(1234L, child["observed_at_ms"])
    }

    @Test
    fun `snapshot metadata carries owner transport state and diagnostic fields`() {
        val snapshot =
            parseInterfaceStatsSnapshot(
                """{"transport_enabled":true,"interfaces":[{"name":"rnode","type":"ColumbaRNodeInterface","is_rnode":true,"rate_source":"rns_direct"}]}""",
            )!!

        assertEquals(true, snapshot.transportEnabled)
        assertEquals(true, snapshot.interfaces.single()["is_rnode"])
        assertEquals("rns_direct", snapshot.interfaces.single()["rate_source"])
    }

    @Test
    fun `malformed JSON and null inputs resolve as absent`() {
        assertNull(targetedInterfaceStatsFromJson("mac", null))
        assertNull(targetedInterfaceStatsFromJson("mac", "not json"))
        assertNull(targetedInterfaceStatsFromJson("mac", """{"matches":[]}"""))
        assertNull(targetedInterfaceStatsFromJson("mac", """{"matches":[{"rawName":"mac","stats":{"online":true}}]}"""))
    }
}
