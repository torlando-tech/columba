"""Controlled-fake tests for the owner-aware Reticulum stats snapshot adapter."""

import importlib.util
import json
import sys
import types
import unittest
from pathlib import Path


EVENT_BRIDGE_PATH = Path(__file__).resolve().parents[2] / "main/python/event_bridge.py"


class FakeReticulumInstance:
    def __init__(self, stats, shared=False):
        self.stats = stats
        self.is_connected_to_shared_instance = shared
        self.calls = 0

    def get_interface_stats(self):
        self.calls += 1
        return self.stats


class InterfaceStatsSnapshotTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.rns = types.ModuleType("RNS")
        for name, level in (
            ("LOG_DEBUG", 1),
            ("LOG_WARNING", 2),
            ("LOG_ERROR", 3),
            ("LOG_NOTICE", 4),
        ):
            setattr(cls.rns, name, level)
        cls.rns.log = lambda *args, **kwargs: None
        cls.rns.Transport = types.SimpleNamespace(interfaces=[])
        cls.rns.Reticulum = types.SimpleNamespace(get_instance=lambda: None)
        sys.modules["RNS"] = cls.rns
        sys.modules["LXMF"] = types.ModuleType("LXMF")

        spec = importlib.util.spec_from_file_location(
            "event_bridge_interface_stats_snapshot_test", EVENT_BRIDGE_PATH
        )
        assert spec is not None and spec.loader is not None
        cls.module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cls.module)

    def setUp(self):
        self.instance = None
        self.rns.Reticulum.get_instance = lambda: self.instance
        self.rns.Transport.interfaces = []

    def test_shared_targeted_lookup_uses_one_owner_snapshot(self):
        self.instance = FakeReticulumInstance(
            {
                "interfaces": [
                    {
                        "hash": b"owner-hash",
                        "name": "TCPInterface[owner]",
                        "short_name": "owner",
                        "type": "TCPInterface",
                        "status": True,
                        "rxb": 100,
                        "txb": 200,
                        "rxs": 8000.0,
                        "txs": 4000.0,
                    }
                ],
                "rxb": 100,
                "txb": 200,
            },
            shared=True,
        )
        # A shared client's local loopback row must never be used as a fallback.
        self.rns.Transport.interfaces = [object()]

        raw = self.module.serialize_interface_stats("owner")
        result = json.loads(raw)

        self.assertEqual(1, self.instance.calls)
        self.assertEqual("shared_client", result["source_scope"])
        self.assertEqual("owner", result["matches"][0]["rawName"])
        self.assertEqual(
            {
                "online": True,
                "rxb": 100,
                "txb": 200,
                "rxs": 8000.0,
                "txs": 4000.0,
                "rx_rate_available": True,
                "tx_rate_available": True,
                "rate_source": "rns_direct",
            },
            result["matches"][0]["stats"],
        )

    def test_bulk_snapshot_projects_owner_rows_and_resolves_parent_hashes(self):
        self.instance = FakeReticulumInstance(
            {
                "interfaces": [
                    {
                        "hash": b"parent-hash",
                        "name": "TCPInterface[parent]",
                        "short_name": "parent",
                        "type": "TCPInterface",
                        "status": True,
                        "rxb": 2**32 + 10,
                        "txb": 2**33 + 20,
                        "rxs": 8000.0,
                        "txs": 0.0,
                    },
                    {
                        "hash": b"child-hash",
                        "name": "BLEPeerInterface[child]",
                        "short_name": "child",
                        "type": "BLEPeerInterface",
                        "status": True,
                        "rxb": 30,
                        "txb": 40,
                        "rxs": 0,
                        "txs": 0,
                        "parent_interface_hash": b"parent-hash",
                    },
                ],
                "rxb": 2**32 + 40,
                "txb": 2**33 + 60,
                "rxs": 8000.0,
                "txs": 0.0,
                "arxb": 123,
                "private_rpc_key": b"must-not-cross",
            }
        )

        result = json.loads(self.module.serialize_interface_stats_snapshot())

        self.assertEqual(1, self.instance.calls)
        self.assertEqual("embedded", result["source_scope"])
        self.assertGreater(result["observed_at_ms"], 0)
        self.assertEqual(
            {"rxb": 2**32 + 40, "txb": 2**33 + 60, "rxs": 8000.0, "txs": 0.0, "arxb": 123},
            result["totals"],
        )
        parent, child = result["interfaces"]
        self.assertEqual("parent", parent["name"])
        self.assertEqual(2**32 + 10, parent["rx_bytes"])
        self.assertEqual(2**33 + 20, parent["tx_bytes"])
        self.assertEqual(8000.0, parent["rxs"])
        self.assertTrue(parent["rx_rate_available"])
        self.assertTrue(parent["tx_rate_available"])
        self.assertEqual("rns_direct", parent["rate_source"])
        self.assertEqual("parent", child["parent_name"])
        self.assertEqual(b"parent-hash".hex(), child["parent_hash"])
        self.assertFalse(child["rx_rate_available"])
        self.assertFalse(child["tx_rate_available"])
        self.assertNotIn("rxs", child)
        self.assertEqual("unsupported", child["rate_source"])
        self.assertNotIn("private_rpc_key", result)

    def test_shared_failure_and_empty_success_are_distinct(self):
        self.instance = FakeReticulumInstance(None, shared=True)

        failure = json.loads(self.module.serialize_interface_stats_snapshot())
        self.assertIn("error", failure)

        self.instance = FakeReticulumInstance({"interfaces": []}, shared=True)
        empty = json.loads(self.module.serialize_interface_stats_snapshot())
        self.assertNotIn("error", empty)
        self.assertEqual([], empty["interfaces"])
        self.assertIsNone(self.module.serialize_interface_stats("owner"))

    def test_partial_rows_keep_rate_availability_explicit(self):
        self.instance = FakeReticulumInstance(
            {
                "interfaces": [
                    {
                        "hash": b"partial-hash",
                        "short_name": "partial",
                        "type": "ColumbaRNodeInterface",
                        "rxs": None,
                    }
                ]
            }
        )

        row = json.loads(self.module.serialize_interface_stats_snapshot())["interfaces"][0]

        self.assertTrue(row["is_rnode"])
        self.assertNotIn("online", row)
        self.assertNotIn("rx_bytes", row)
        self.assertFalse(row["rx_rate_available"])
        self.assertFalse(row["tx_rate_available"])
        self.assertEqual("unsupported", row["rate_source"])

    def test_shared_host_scope_and_transport_state_come_from_owner(self):
        self.instance = FakeReticulumInstance(
            {"interfaces": [], "transport_id": b"owner-transport"}
        )
        self.instance.is_shared_instance = True

        result = json.loads(self.module.serialize_interface_stats_snapshot())

        self.assertEqual("shared_host", result["source_scope"])
        self.assertTrue(result["transport_enabled"])

        self.instance.stats = {"interfaces": []}
        result = json.loads(self.module.serialize_interface_stats_snapshot())
        self.assertFalse(result["transport_enabled"])

    def test_owner_path_and_transport_projections(self):
        class PathInstance(FakeReticulumInstance):
            def __init__(self):
                super().__init__({"interfaces": [], "transport_id": b"transport"}, shared=True)
                self.path_calls = 0
                self.next_hop_destination = None

            def get_path_table(self):
                self.path_calls += 1
                return [
                    {"hash": b"destination", "hops": 3, "interface": "wlan0"},
                    {"hash": b"partial", "hops": None, "interface": None},
                ]

            def get_next_hop_if_name(self, destination):
                self.next_hop_destination = destination
                return "wlan0"

        self.instance = PathInstance()

        paths = json.loads(self.module.serialize_path_table())
        self.assertEqual(1, self.instance.path_calls)
        self.assertEqual(b"destination".hex(), paths["paths"][0]["hash"])
        self.assertEqual(3, paths["paths"][0]["hops"])
        self.assertEqual("wlan0", paths["paths"][0]["interface"])
        self.assertIsNone(paths["paths"][1]["hops"])

        next_hop = json.loads(self.module.serialize_next_hop_interface_name(b"destination".hex()))
        self.assertEqual("wlan0", next_hop["name"])
        self.assertEqual(b"destination", self.instance.next_hop_destination)

        transport = json.loads(self.module.serialize_transport_enabled())
        self.assertTrue(transport["transport_enabled"])

    def test_path_projection_failures_are_explicit(self):
        self.instance = FakeReticulumInstance(None, shared=True)

        self.assertIn("error", json.loads(self.module.serialize_path_table()))
        self.assertIn("error", json.loads(self.module.serialize_next_hop_interface_name("00")))
        self.assertIn("error", json.loads(self.module.serialize_transport_enabled()))

    def test_shared_rows_never_borrow_local_loopback_diagnostics(self):
        local = types.SimpleNamespace(
            OUT=True,
            status_reason="local loopback",
            get_hash=lambda: b"local-hash",
        )
        self.rns.Transport.interfaces = [local]
        self.instance = FakeReticulumInstance(
            {
                "interfaces": [
                    {
                        "hash": b"local-hash",
                        "name": "LocalClientInterface[4242]",
                        "short_name": "4242",
                        "type": "LocalClientInterface",
                        "status": True,
                        "rxb": 1,
                        "txb": 2,
                        "rxs": 0,
                        "txs": 0,
                    }
                ]
            },
            shared=True,
        )

        row = json.loads(self.module.serialize_interface_stats_snapshot())["interfaces"][0]

        self.assertNotIn("can_send", row)
        self.assertNotIn("status_reason", row)
        self.assertNotIn("battery", row)
        self.assertFalse(row["rx_rate_available"])
        self.assertFalse(row["tx_rate_available"])
        self.assertEqual("unsupported", row["rate_source"])

    def test_transport_diagnostics_use_owner_for_shared_clients(self):
        class DiagnosticsInstance(FakeReticulumInstance):
            def __init__(self, shared):
                super().__init__({"interfaces": []}, shared=shared)
                self.diagnostic_calls = []

            def get_path_table(self):
                self.diagnostic_calls.append("path")
                return [{"hash": b"one"}, {"hash": b"two"}]

            def get_rate_table(self):
                self.diagnostic_calls.append("announce")
                return [{"hash": b"one"}, {"hash": b"two"}, {"hash": b"three"}]

            def get_link_count(self):
                self.diagnostic_calls.append("link")
                return 4

        self.instance = DiagnosticsInstance(shared=True)
        self.rns.Transport.path_table = {"local": object()}
        self.rns.Transport.announce_table = {"local": object()}
        self.rns.Transport.link_count = lambda: 99

        result = json.loads(self.module.serialize_transport_diagnostics())

        self.assertEqual(2, result["path_table_size"])
        self.assertEqual(3, result["announce_table_size"])
        self.assertEqual(4, result["link_table_size"])
        self.assertEqual(["path", "announce", "link"], self.instance.diagnostic_calls)

        embedded = DiagnosticsInstance(shared=False)
        self.instance = embedded
        self.rns.Transport.path_table = {"one": object(), "two": object()}
        self.rns.Transport.announce_table = {"one": object()}
        self.rns.Transport.link_count = lambda: 7

        result = json.loads(self.module.serialize_transport_diagnostics())

        self.assertEqual(2, result["path_table_size"])
        self.assertEqual(1, result["announce_table_size"])
        self.assertEqual(7, result["link_table_size"])
        self.assertEqual([], embedded.diagnostic_calls)

    def test_transport_diagnostics_failures_are_explicit(self):
        self.instance = FakeReticulumInstance(None, shared=True)

        result = json.loads(self.module.serialize_transport_diagnostics())

        self.assertIn("error", result)

    def test_local_rows_keep_legacy_display_types_and_targeted_class(self):
        for class_name, display_type in (
            ("LocalServerInterface", "Shared Instance (host)"),
            ("LocalClientInterface", "Shared Instance (client)"),
        ):
            self.instance = FakeReticulumInstance(
                {
                    "interfaces": [
                        {
                            "hash": b"local-hash",
                            "name": class_name + "[4242]",
                            "short_name": "4242",
                            "type": class_name,
                            "status": True,
                            "rxb": 1,
                            "txb": 2,
                        }
                    ]
                },
                shared=True,
            )

            row = json.loads(self.module.serialize_interface_stats_snapshot())["interfaces"][0]

            self.assertEqual(display_type, row["type"])
            self.assertEqual(class_name, row["interface_class"])

        targeted = json.loads(self.module.serialize_interface_stats("4242"))
        self.assertEqual("LocalClientInterface", targeted["matches"][0]["className"])


if __name__ == "__main__":
    unittest.main()
