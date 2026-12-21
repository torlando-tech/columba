import importlib.util
import sys
import types
import unittest
from pathlib import Path


EVENT_BRIDGE_PATH = Path(__file__).resolve().parents[2] / "main/python/event_bridge.py"


class FakeCallback:
    def __init__(self):
        self.payloads = []

    def onEvent(self, payload):
        self.payloads.append(payload)


class SyntheticIdentity:
    def __init__(self, hash_bytes, public_key_bytes):
        self.hash = hash_bytes
        self._public_key = public_key_bytes

    def get_public_key(self):
        return self._public_key


class BadHashIdentity:
    @property
    def hash(self):
        raise AttributeError("identity has no hash")

    def get_public_key(self):
        return b"public-key"


class BadPublicKeyIdentity:
    hash = b"identity"

    def get_public_key(self):
        raise ValueError("identity public key is unusable")


class FakeIface:
    def __str__(self):
        return "AutoInterface[wlan0]"


class SyntheticMessage:
    def __init__(self, **kwargs):
        for name, value in kwargs.items():
            setattr(self, name, value)

    def __getattr__(self, name):
        # Mirror LXMessage attributes that are absent on minimal test payloads.
        raise AttributeError(name)


class DirectBytesBridgeTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        rns = types.ModuleType("RNS")
        setattr(rns, "LOG_DEBUG", 1)
        setattr(rns, "LOG_ERROR", 3)
        cls.logs = []
        setattr(rns, "log", lambda message, *args: cls.logs.append(str(message)))
        setattr(
            rns,
            "Transport",
            types.SimpleNamespace(
                PATHFINDER_M=128,
                hops_to=lambda destination_hash: 2,
                path_table={},
            ),
        )
        sys.modules["RNS"] = rns

        lxmf = types.ModuleType("LXMF")
        lxmf.LXMessage = types.SimpleNamespace(SOURCE_UNKNOWN=2)
        sys.modules["LXMF"] = lxmf

        spec = importlib.util.spec_from_file_location(
            "event_bridge_direct_bytes_contract_test", EVENT_BRIDGE_PATH
        )
        assert spec is not None and spec.loader is not None
        cls.module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cls.module)

    def setUp(self):
        self.logs.clear()
        self.module._collector_enabled = False
        self.module._incoming_message_size_limit_kb = 0
        self.module._reset_announce_dispatch()
        self.announce_callback = FakeCallback()
        self.delivery_callback = FakeCallback()
        setattr(self.module, "_on_announce", self.announce_callback)
        setattr(self.module, "_on_lxmf_delivery", self.delivery_callback)
        self.module.RNS.Transport.path_table = {
            bytes([0, 128, 255, 17]): [None, 0, 0, None, None, FakeIface()],
        }

    def test_tracked_announce_aspects_carry_owned_direct_bytes(self):
        aspects = (
            "lxmf.delivery",
            "lxmf.propagation",
            "nomadnetwork.node",
            "lxst.telephony",
        )
        for index, aspect in enumerate(aspects):
            destination = bytearray([0, 128, 255, 17])
            identity_hash = bytearray([0x00, 0x80, 0xFF, 0xAB] * 8)
            public_key = bytearray([0x00, 0xFF, 0x80, 0x7F] * 16)
            identity = SyntheticIdentity(identity_hash, public_key)
            app_data = bytearray([0x00, 0x80, 0xFF, index])
            packet_hash = bytearray([0x00, 0xFF, 0x80, 0xAB])

            self.module._AnnounceHandler(aspect).received_announce(
                destination,
                identity,
                app_data,
                packet_hash,
                index % 2 == 1,
            )

            # Mutate every source buffer and identity field after hand-off;
            # dispatch must see the snapshot captured at received_announce.
            destination[:] = b"\x44" * len(destination)
            identity_hash[:] = b"\x55" * len(identity_hash)
            public_key[:] = b"\x66" * len(public_key)
            identity.hash = bytearray(b"\x77" * 4)
            identity._public_key = bytearray(b"\x88" * 4)
            app_data[:] = b"\x99" * len(app_data)
            packet_hash[:] = b"\xAA" * len(packet_hash)

            self.assertTrue(self.module._flush_announce_queue(2.0))

        self.assertEqual(len(aspects), len(self.announce_callback.payloads))
        for index, aspect in enumerate(aspects):
            payload = self.announce_callback.payloads[index]
            self.assertEqual(aspect, payload["aspect"])
            self.assertEqual(bytes([0, 128, 255, 17]), payload["destination_hash"])
            self.assertEqual(bytes([0x00, 0x80, 0xFF, 0xAB] * 8), payload["identity_hash"])
            self.assertEqual(bytes([0x00, 0xFF, 0x80, 0x7F] * 16), payload["public_key"])
            self.assertEqual(bytes([0x00, 0x80, 0xFF, index]), payload["app_data"])
            self.assertEqual(bytes([0x00, 0xFF, 0x80, 0xAB]), payload["announce_packet_hash"])
            self.assertEqual(index % 2 == 1, payload["is_path_response"])
            self.assertEqual(2, payload["hops"])
            self.assertEqual("AutoInterface[wlan0]", payload["receiving_interface"])
            for field in (
                "destination_hash",
                "identity_hash",
                "public_key",
                "app_data",
                "announce_packet_hash",
            ):
                self.assertIsInstance(payload[field], bytes)
                self.assertNotIsInstance(payload[field], str)

    def test_empty_bytes_and_none_remain_distinct_in_announce_payload(self):
        identity_empty = SyntheticIdentity(b"", b"")
        handler = self.module._AnnounceHandler("lxmf.delivery")
        handler.received_announce(bytes([0, 128, 255, 17]), identity_empty, b"", b"", False)
        destination_none_identity = SyntheticIdentity(None, None)
        handler.received_announce(
            bytes([0, 128, 255, 17]),
            destination_none_identity,
            None,
            None,
            False,
        )
        self.assertTrue(self.module._flush_announce_queue(2.0))

        empty_payload, none_payload = self.announce_callback.payloads
        self.assertEqual(b"", empty_payload["identity_hash"])
        self.assertEqual(b"", empty_payload["public_key"])
        self.assertEqual(b"", empty_payload["app_data"])
        self.assertEqual(b"", empty_payload["announce_packet_hash"])
        self.assertIsNone(none_payload["identity_hash"])
        self.assertIsNone(none_payload["public_key"])
        self.assertIsNone(none_payload["app_data"])
        self.assertIsNone(none_payload["announce_packet_hash"])

    def test_invalid_identities_and_malformed_announces_do_not_poison_queue(self):
        handler = self.module._AnnounceHandler("lxmf.delivery")
        destination = bytes([0, 128, 255, 17])
        good_identity = SyntheticIdentity(b"identity", b"public-key")

        handler.received_announce(destination, None, b"app", b"packet", False)
        handler.received_announce(destination, BadHashIdentity(), b"app", b"packet", False)
        handler.received_announce(destination, BadPublicKeyIdentity(), b"app", b"packet", False)
        # Malformed field conversion queues a rejection item; worker stays alive.
        handler.received_announce(object(), good_identity, b"app", b"packet", False)
        handler.received_announce(destination, good_identity, b"valid-app", b"packet", True)
        self.assertTrue(self.module._flush_announce_queue(2.0))

        self.assertEqual(1, len(self.announce_callback.payloads))
        payload = self.announce_callback.payloads[0]
        self.assertEqual(b"valid-app", payload["app_data"])
        self.assertTrue(payload["is_path_response"])
        self.assertTrue(
            any("announce dispatch failed" in message for message in self.logs),
            f"expected dispatch rejection log, got {self.logs}",
        )

    def test_lxmf_delivery_payload_uses_direct_bytes_and_text_only_keys(self):
        source_hash = bytearray([0, 128, 255, 1])
        destination_hash = bytearray([0, 255, 128, 2])
        packed = bytearray([0, 128, 255, 0xAA])
        message = SyntheticMessage(
            hash=b"message-hash",
            source_hash=source_hash,
            destination_hash=destination_hash,
            title=b"title",
            content=b"content",
            timestamp=1700000000.5,
            signature_validated=False,
            unverified_reason=self.module.LXMF.LXMessage.SOURCE_UNKNOWN,
            packed=packed,
            stamp_valid=True,
            method=2,
            fields={4: bytearray([0, 128, 255])},
            receiving_interface=FakeIface(),
            receiving_hops=3,
            rssi=-65,
            snr=7.5,
        )

        self.module._lxmf_delivery_callback(message)
        self.assertEqual(1, len(self.delivery_callback.payloads))
        payload = self.delivery_callback.payloads[0]

        self.assertEqual(bytes([0, 128, 255, 1]), payload["source_hash"])
        self.assertEqual(bytes([0, 255, 128, 2]), payload["destination_hash"])
        self.assertEqual(bytes([0, 128, 255, 0xAA]), payload["signature_evidence"])
        for field in ("source_hash", "destination_hash", "signature_evidence"):
            self.assertIsInstance(payload[field], bytes)
            self.assertNotIsInstance(payload[field], str)
        # Persistent identifier key stays textual hex; fields map stays JSON text.
        self.assertEqual("6d6573736167652d68617368", payload["hash"])
        self.assertEqual('{"4": "0080ff"}', payload["fields_json"])
        self.assertEqual("AutoInterface[wlan0]", payload["receiving_interface"])
        self.assertEqual(3, payload["receiving_hops"])
        self.assertEqual(-65, payload["rssi"])
        self.assertEqual(7.5, payload["snr"])
        self.assertEqual("content", payload["content"])
        self.assertEqual("title", payload["title"])
        self.assertEqual(2, payload["method"])
        self.assertTrue(payload["stamp_valid"])
        self.assertFalse(payload["signature_validated"])
        self.assertEqual(self.module.LXMF.LXMessage.SOURCE_UNKNOWN, payload["unverified_reason"])
        self.assertEqual(1700000000.5, payload["timestamp"])

        # Snapshot ownership: mutating source buffers after emission leaves
        # the emitted payload bytes unchanged.
        source_hash[:] = b"\x44" * len(source_hash)
        destination_hash[:] = b"\x55" * len(destination_hash)
        packed[:] = b"\x66" * len(packed)
        self.assertEqual(bytes([0, 128, 255, 1]), payload["source_hash"])
        self.assertEqual(bytes([0, 255, 128, 2]), payload["destination_hash"])
        self.assertEqual(bytes([0, 128, 255, 0xAA]), payload["signature_evidence"])

    def test_lxmf_delivery_empty_and_none_buffers_remain_distinct(self):
        message = SyntheticMessage(
            hash=None,
            source_hash=b"",
            destination_hash=None,
            title=None,
            content=b"",
            timestamp=None,
            signature_validated=True,
            unverified_reason=None,
            packed=None,
            stamp_valid=False,
            method=None,
            fields=None,
            receiving_interface=None,
            receiving_hops=None,
            rssi=None,
            snr=None,
        )
        self.module._lxmf_delivery_callback(message)
        payload = self.delivery_callback.payloads[0]
        self.assertEqual(b"", payload["source_hash"])
        self.assertIsNone(payload["destination_hash"])
        self.assertIsNone(payload["hash"])
        self.assertIsNone(payload["signature_evidence"])
        self.assertIsNone(payload["fields_json"])
        self.assertIsNone(payload["unverified_reason"])
        self.assertIsNone(payload["method"])
        self.assertEqual("", payload["content"])


if __name__ == "__main__":
    unittest.main()
