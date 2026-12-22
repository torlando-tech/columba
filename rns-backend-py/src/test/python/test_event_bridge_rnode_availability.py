"""Targeted Python stats lookup and RNode registry battery/availability tests.

These pin the provider-side counting contracts:
- battery reads never enumerate RNS.Transport.interfaces;
- availability is derived from the live RNode registry across register,
  online-change, detach and unregister/replacement;
- serialize_interface_stats reads only interface names until the first valid
  match, never stats for unrelated interfaces, skips malformed candidates and
  resolves local shared-instance aliases with the Kotlin label rules.
"""

import importlib.util
import json
import sys
import threading
import types
import unittest
from pathlib import Path


EVENT_BRIDGE_PATH = Path(__file__).resolve().parents[2] / "main/python/event_bridge.py"


class CountingTransport:
    def __init__(self):
        self._interfaces = []
        self.interface_reads = 0
        self.PATHFINDER_M = 128
        self.path_table = {}

    @property
    def interfaces(self):
        self.interface_reads += 1
        return self._interfaces

    def hops_to(self, destination_hash):
        return 1




class EventBridgeRNodeAvailabilityTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        rns = types.ModuleType("RNS")
        for name_value, level in (
            ("LOG_DEBUG", 1),
            ("LOG_WARNING", 2),
            ("LOG_ERROR", 3),
            ("LOG_NOTICE", 4),
        ):
            setattr(rns, name_value, level)
        rns.log = lambda *args, **kwargs: None
        rns.Transport = CountingTransport()
        sys.modules["RNS"] = rns
        sys.modules["LXMF"] = types.ModuleType("LXMF")

        spec = importlib.util.spec_from_file_location(
            "event_bridge_rnode_availability_test", EVENT_BRIDGE_PATH
        )
        assert spec is not None and spec.loader is not None
        cls.module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cls.module)
        cls.rns = rns

    def setUp(self):
        self.emitted = []
        self.module._rnode_interfaces.clear()
        self.module._rnode_available = False
        self.module._on_rnode_availability = types.SimpleNamespace(
            onEvent=lambda payload: self.emitted.append(payload)
        )
        self.rns.Transport._interfaces = []
        self.rns.Transport.interface_reads = 0

    def _make_rnode(self, name, online=True, battery=None, detached=False, fail=()):
        # A dedicated fake because make_iface's getter closure can't return a
        # property-backed battery value cleanly through __getattr__.
        class RNode:
            def __init__(self):
                self._name = name
                self._online = online
                self.detached = detached
                self._battery = battery
                self._fail = set(fail)
                self.battery_reads = 0

            @property
            def name(self):
                if "name" in self._fail:
                    raise RuntimeError("name failed")
                return self._name

            @property
            def online(self):
                if "online" in self._fail:
                    raise RuntimeError("online failed")
                return self._online

            def get_battery(self):
                self.battery_reads += 1
                if "battery" in self._fail:
                    raise RuntimeError("battery failed")
                return self._battery

        return RNode()

    def test_absent_rnode_battery_never_enumerates_transport(self):
        self.assertEqual(None, self.module.get_rnode_battery())
        self.assertEqual(0, self.rns.Transport.interface_reads)

    def test_offline_registered_rnode_does_not_read_battery_or_emit(self):
        node = self._make_rnode("RNode A", online=False, battery=82)
        self.module.register_rnode_interface(node)
        self.assertFalse(self.module._rnode_available)
        self.assertEqual([], self.emitted)
        self.assertEqual(None, self.module.get_rnode_battery())
        self.assertEqual(0, node.battery_reads)
        self.assertEqual(0, self.rns.Transport.interface_reads)

    def test_online_transition_reads_registered_battery_and_clears_on_removal(self):
        node = self._make_rnode("RNode A", online=False, battery=82)
        self.module.register_rnode_interface(node)

        node._online = True
        self.module.rnode_interface_online_changed()
        self.assertTrue(self.module._rnode_available)
        self.assertEqual([{"available": True}], self.emitted)
        self.assertEqual(82, self.module.get_rnode_battery())
        self.assertEqual(1, node.battery_reads)
        self.assertEqual(0, self.rns.Transport.interface_reads)

        node._online = False
        self.module.rnode_interface_online_changed()
        self.assertFalse(self.module._rnode_available)
        self.assertEqual([{"available": True}, {"available": False}], self.emitted)
        self.assertEqual(None, self.module.get_rnode_battery())
        self.assertEqual(1, node.battery_reads)

    def test_online_interface_wins_when_an_earlier_registered_rnode_is_offline(self):
        offline = self._make_rnode("RNode Offline", online=False, battery=91)
        online = self._make_rnode("RNode Online", online=True, battery=47)
        self.module.register_rnode_interface(offline)
        self.module.register_rnode_interface(online)
        self.assertTrue(self.module._rnode_available)
        self.assertEqual(47, self.module.get_rnode_battery())
        self.assertEqual(0, offline.battery_reads)
        self.assertEqual(1, online.battery_reads)

    def test_unknown_battery_preserves_availability_and_keeps_getter_readable(self):
        node = self._make_rnode("RNode Unknown", online=True, battery=None)
        self.module.register_rnode_interface(node)
        self.assertTrue(self.module._rnode_available)
        self.assertEqual(None, self.module.get_rnode_battery())
        self.assertEqual(1, node.battery_reads)
        # Availability is not an absent-battery sentinel: hardware is live.
        self.assertTrue(self.module._rnode_available)
        self.assertEqual([{"available": True}], self.emitted)

    def test_detached_and_unregistered_interfaces_remove_availability(self):
        first = self._make_rnode("RNode 1", online=True, battery=70)
        second = self._make_rnode("RNode 2", online=True, battery=60)
        self.module.register_rnode_interface(first)
        self.module.register_rnode_interface(second)
        self.assertEqual([{"available": True}], self.emitted)

        first.detached = True
        self.module.rnode_interface_online_changed()
        self.assertTrue(self.module._rnode_available)
        self.assertEqual(60, self.module.get_rnode_battery())

        self.module.unregister_rnode_interface(second)
        self.assertFalse(self.module._rnode_available)
        self.assertEqual([{"available": True}, {"available": False}], self.emitted)
        self.assertEqual(None, self.module.get_rnode_battery())

    def test_replacement_with_same_name_keeps_new_online_interface(self):
        old = self._make_rnode("RNode Replacement", online=False, battery=10)
        new = self._make_rnode("RNode Replacement", online=True, battery=88)
        self.module.register_rnode_interface(old)
        self.module.register_rnode_interface(new)
        self.assertTrue(self.module._rnode_available)
        # Old interface's late unregister must not remove the replacement.
        self.module.unregister_rnode_interface(old)
        self.assertTrue(self.module._rnode_available)
        self.assertEqual(88, self.module.get_rnode_battery())
        self.assertEqual(0, old.battery_reads)
        self.assertEqual(1, new.battery_reads)

    def test_reset_clears_registry_and_emits_false_once(self):
        node = self._make_rnode("RNode Reset", online=True, battery=55)
        self.module.register_rnode_interface(node)
        self.assertEqual([{"available": True}], self.emitted)
        self.module._reset_rnode_registry()
        self.assertFalse(self.module._rnode_available)
        self.assertEqual([{"available": True}, {"available": False}], self.emitted)
        self.assertEqual(None, self.module.get_rnode_battery())

    def test_registry_getter_exception_returns_none_without_transport_scan(self):
        node = self._make_rnode("RNode Broken", online=True, fail=("battery",))
        self.module.register_rnode_interface(node)
        self.assertTrue(self.module._rnode_available)
        self.assertEqual(None, self.module.get_rnode_battery())
        self.assertEqual(1, node.battery_reads)
        self.assertEqual(0, self.rns.Transport.interface_reads)

    def test_concurrent_availability_updates_serialize(self):
        false_node = self._make_rnode("RNode False", online=False)
        true_node = self._make_rnode("RNode True", online=True, battery=64)
        self.module.register_rnode_interface(false_node)
        self.emitted.clear()

        entered = threading.Event()
        release = threading.Event()
        first_call = True

        def controlled_availability():
            nonlocal first_call
            if first_call:
                first_call = False
                entered.set()
                release.wait(2)
                return False
            return True

        original = self.module._rnode_registry_available
        self.module._rnode_registry_available = controlled_availability
        t1 = threading.Thread(target=self.module.rnode_interface_online_changed)
        t2 = None
        t1.start()
        try:
            self.assertTrue(entered.wait(2), "first publisher must reach the blocked availability probe")
            t2_started = threading.Event()

            def register_true():
                t2_started.set()
                self.module.register_rnode_interface(true_node)

            t2 = threading.Thread(target=register_true)
            t2.start()
            self.assertTrue(t2_started.wait(2))
            t2.join(0.5)
            self.assertTrue(
                t2.is_alive(),
                "register must wait for the availability update lock",
            )
        finally:
            release.set()
            t1.join(2)
            if t2 is not None:
                t2.join(2)
            self.module._rnode_registry_available = original

        self.assertFalse(t1.is_alive())
        if t2 is not None:
            self.assertFalse(t2.is_alive())
        self.assertTrue(self.module._rnode_available)
        self.assertEqual({"available": True}, self.emitted[-1])


class SerializeInterfaceStatsTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        rns = types.ModuleType("RNS")
        for name_value, level in (
            ("LOG_DEBUG", 1),
            ("LOG_WARNING", 2),
            ("LOG_ERROR", 3),
            ("LOG_NOTICE", 4),
        ):
            setattr(rns, name_value, level)
        rns.log = lambda *args, **kwargs: None
        rns.Transport = CountingTransport()
        sys.modules["RNS"] = rns
        sys.modules["LXMF"] = types.ModuleType("LXMF")

        spec = importlib.util.spec_from_file_location(
            "event_bridge_interface_stats_test", EVENT_BRIDGE_PATH
        )
        assert spec is not None and spec.loader is not None
        cls.module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cls.module)
        cls.rns = rns

    def setUp(self):
        self.rns.Transport._interfaces = []
        self.rns.Transport.interface_reads = 0

    def _iface(self, cls_name, name, online=True, rxb=10, txb=20, extras=None, fail=None):
        extras = extras or {}
        fail = fail or set()
        counts = {"name": 0, "online": 0, "rxb": 0, "txb": 0}
        for key in extras:
            counts[key] = 0

        def read(key, value):
            counts[key] += 1
            if key in fail:
                raise RuntimeError(f"malformed attr: {key}")
            return value

        class Interface:
            @property
            def name(self):
                return read("name", name)

            @property
            def online(self):
                return read("online", online)

            @property
            def rxb(self):
                return read("rxb", rxb)

            @property
            def txb(self):
                return read("txb", txb)

            def __getattr__(self, attr):
                if attr in extras:
                    return read(attr, extras[attr])
                raise AttributeError(attr)

            def __init__(self):
                self.counts = counts

        Interface.__name__ = cls_name
        return Interface()

    def _result(self, interface_name):
        raw = self.module.serialize_interface_stats(interface_name)
        return None if raw is None else json.loads(raw)

    def test_targeted_match_reads_only_names_until_first_valid_match(self):
        unrelated = self._iface("TCPInterface", "TCP A", online=False, rxb=1, txb=2)
        local = self._iface(
            "LocalServerInterface",
            "Reticulum",
            extras={"bind_port": "4000", "socket_path": None},
        )
        target = self._iface("TCPInterface", "TCP B", online=True, rxb=123, txb=456)
        later = self._iface("TCPInterface", "TCP C", online=False, rxb=9, txb=9)
        self.rns.Transport._interfaces = [unrelated, local, target, later]

        result = self._result("TCP B")
        self.assertEqual(
            {
                "className": "TCPInterface",
                "rawName": "TCP B",
                "stats": {"online": True, "rxb": 123, "txb": 456},
            },
            result["matches"][0],
        )
        self.assertEqual(len(result["matches"]), 1)
        self.assertEqual(1, self.rns.Transport.interface_reads)
        # Unrelated normal and non-local-prefix local interfaces never touch stats
        # or optional local attributes, and the scan stops after the match.
        self.assertEqual(0, unrelated.counts["online"])
        self.assertEqual(0, unrelated.counts["rxb"])
        self.assertEqual(0, unrelated.counts["txb"])
        self.assertEqual(0, local.counts["bind_port"])
        self.assertEqual(1, target.counts["online"])
        self.assertEqual(1, target.counts["rxb"])
        self.assertEqual(1, target.counts["txb"])
        self.assertEqual(0, later.counts["name"])
        self.assertEqual(0, later.counts["online"])

    def test_malformed_first_candidate_is_skipped_and_later_duplicate_wins(self):
        malformed = self._iface(
            "TCPInterface", "TCP Dup", online=True, rxb=1, txb=2, fail={"online"}
        )
        valid = self._iface("TCPInterface", "TCP Dup", online=False, rxb=321, txb=654)
        later = self._iface("TCPInterface", "TCP Other", online=True)
        self.rns.Transport._interfaces = [malformed, valid, later]

        result = self._result("TCP Dup")
        self.assertEqual(
            {"online": False, "rxb": 321, "txb": 654},
            result["matches"][0]["stats"],
        )
        self.assertEqual(1, malformed.counts["online"])
        self.assertEqual(1, valid.counts["online"])
        self.assertEqual(0, later.counts["name"])

    def test_malformed_local_optional_field_falls_back_to_default_label(self):
        local = self._iface(
            "LocalServerInterface",
            "Reticulum",
            extras={"bind_port": "4000", "socket_path": None},
            fail={"bind_port"},
        )
        self.rns.Transport._interfaces = [local]

        result = self._result("Shared Instance @ TCP 37428")
        self.assertEqual("LocalServerInterface", result["matches"][0]["className"])
        self.assertEqual(
            {"online": True, "rxb": 10, "txb": 20}, result["matches"][0]["stats"]
        )
        self.assertIsNone(result["matches"][0]["bind_port"])
        self.assertIsNone(result["matches"][0]["socket_path"])

    def test_local_aliases_match_without_reading_unmatched_stats(self):
        unmatched_local = self._iface(
            "LocalClientInterface",
            "44910",
            extras={"target_ip": "127.0.0.1", "target_port": "44911"},
        )
        target_local = self._iface(
            "LocalServerInterface",
            "Reticulum",
            extras={"bind_port": "4000", "socket_path": None},
            online=False,
            rxb=7,
            txb=8,
        )
        self.rns.Transport._interfaces = [unmatched_local, target_local]

        result = self._result("Shared Instance @ TCP 4000")
        self.assertEqual(
            {"online": False, "rxb": 7, "txb": 8},
            result["matches"][0]["stats"],
        )
        self.assertEqual(0, unmatched_local.counts["online"])
        self.assertEqual(0, unmatched_local.counts["rxb"])
        self.assertEqual(0, unmatched_local.counts["txb"])

    def test_absent_and_missing_stats_return_none(self):
        interface = self._iface("TCPInterface", "TCP Missing", fail={"online"})
        self.rns.Transport._interfaces = [interface]
        self.assertIsNone(self.module.serialize_interface_stats("No Such"))
        self.assertIsNone(self.module.serialize_interface_stats("TCP Missing"))
        self.assertEqual(1, interface.counts["online"])
        self.assertEqual(0, interface.counts["rxb"])
        self.assertEqual(0, interface.counts["txb"])


if __name__ == "__main__":
    unittest.main()
