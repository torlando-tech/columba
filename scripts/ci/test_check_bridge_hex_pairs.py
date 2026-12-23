"""Unit tests for scripts/ci/check_bridge_hex_pairs.py.

Run: python3 -m unittest discover -s scripts/ci -p 'test_*.py'
Wired into CI through the `budgetTests` finalizer of `cpdCheck`.
"""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from check_bridge_hex_pairs import (  # noqa: E402
    BindingRow,
    ConsumerRow,
    analyze_module,
)


def consumer(callback: str, field: str, kind: str, handler: str | None = None) -> ConsumerRow:
    return ConsumerRow(
        callback=callback,
        handler=handler or f"handle{callback}",
        field=field,
        kind=kind,
        file="PythonEventBridge.kt",
        line=1,
        owner="rns-backend-py",
    )


def binding(call_site: str, argument_index: int, callback: str) -> BindingRow:
    return BindingRow(
        callback=callback,
        call_site=call_site,
        argument_index=argument_index,
        file="PythonRnsRuntime.kt",
        line=1,
        owner="rns-backend-py:wireEventBridge",
    )


ANNOUNCE_CONSUMERS = [
    consumer("onAnnounce", "destination_hash", "DIRECT_BYTES", "handleAnnounce"),
    consumer("onAnnounce", "identity_hash", "DIRECT_BYTES", "handleAnnounce"),
    consumer("onAnnounce", "public_key", "DIRECT_BYTES", "handleAnnounce"),
    consumer("onAnnounce", "app_data", "DIRECT_BYTES", "handleAnnounce"),
    consumer("onAnnounce", "announce_packet_hash", "DIRECT_BYTES", "handleAnnounce"),
    consumer("onAnnounce", "aspect", "TEXT", "handleAnnounce"),
    consumer("onAnnounce", "hops", "SCALAR", "handleAnnounce"),
    consumer("onAnnounce", "is_path_response", "SCALAR", "handleAnnounce"),
    consumer("onAnnounce", "receiving_interface", "TEXT", "handleAnnounce"),
]

ANNOUNCE_BINDINGS = [binding("register_callbacks", 2, "onAnnounce")]


def announce_fixture(payload_expresssions: dict[str, str]) -> str:
    lines = [
        "def _hex(value):",
        "    return None",
        "",
        "def _snapshot_bytes(value):",
        "    return value",
        "",
        "def _snapshot_announce_identity(identity):",
        "    identity_hash = _snapshot_bytes(identity.hash)",
        "    public_key = _snapshot_bytes(identity.get_public_key())",
        '    return ("present", identity_hash, public_key, None)',
        "",
        "def _enqueue_announce(generation, aspect, destination_hash, announced_identity, app_data, packet_hash, flag):",
        "    destination_snapshot = _snapshot_bytes(destination_hash)",
        "    app_data_snapshot = _snapshot_bytes(app_data)",
        "    packet_hash_snapshot = _snapshot_bytes(packet_hash)",
        "    identity_snapshot = _snapshot_announce_identity(announced_identity)",
        "    queue.put_nowait((generation, aspect, destination_snapshot, identity_snapshot, app_data_snapshot, packet_hash_snapshot, bool(flag), None))",
        "",
        "def _dispatch_announce(generation, aspect, destination_hash, identity_snapshot, app_data, announce_packet_hash, is_path_response, validation_error=None):",
        "    identity_kind, identity_hash, public_key, identity_error = identity_snapshot",
        "    recv_iface_name = _format_iface_for_emit(None)",
        "    hops = 1",
        "    payload = {",
    ]
    for field, expr in payload_expresssions.items():
        lines.append(f'        "{field}": {expr},')
    lines += [
        "    }",
        "    _emit(_on_announce, payload)",
        "",
        "def register_callbacks(rns_transport, lxmf_router, on_announce):",
        "    global _on_announce",
        "    _on_announce = on_announce",
    ]
    return "\n".join(lines)


class BridgeHexPairGateTests(unittest.TestCase):
    def test_hex_encoded_announce_fields_fail(self):
        payload = {
            "destination_hash": "_hex(destination_hash)",
            "identity_hash": "_hex(identity_hash)",
            "public_key": "_hex(public_key)",
            "app_data": "_hex(app_data)",
            "announce_packet_hash": "_hex(announce_packet_hash)",
            "aspect": "aspect",
            "hops": "hops",
            "is_path_response": "bool(is_path_response)",
            "receiving_interface": "recv_iface_name",
        }
        result = analyze_module(announce_fixture(payload), ANNOUNCE_CONSUMERS, ANNOUNCE_BINDINGS)
        codes = {finding.code for finding in result.findings}
        self.assertIn("HexEncodedDirectByteCallbackField", codes)
        self.assertEqual(
            5,
            sum(1 for finding in result.findings if finding.code == "HexEncodedDirectByteCallbackField"),
            result.findings,
        )

    def test_direct_snapshot_announce_fields_pass(self):
        payload = {
            "destination_hash": "destination_hash",
            "identity_hash": "identity_hash",
            "public_key": "public_key",
            "app_data": "app_data",
            "announce_packet_hash": "announce_packet_hash",
            "aspect": "aspect",
            "hops": "hops",
            "is_path_response": "bool(is_path_response)",
            "receiving_interface": "recv_iface_name",
        }
        result = analyze_module(announce_fixture(payload), ANNOUNCE_CONSUMERS, ANNOUNCE_BINDINGS)
        self.assertEqual([], result.findings, result.findings)
        self.assertTrue(any("onAnnounce" in item for item in result.emit_inventory), result.emit_inventory)

    def test_hex_decode_consumer_pair_fails_and_direct_decode_mismatch_fails(self):
        payload = {
            "destination_hash": "_hex(destination_hash)",
            "identity_hash": "identity_hash",
            "public_key": "public_key",
            "app_data": "app_data",
            "announce_packet_hash": "announce_packet_hash",
            "aspect": "aspect",
            "hops": "hops",
            "is_path_response": "bool(is_path_response)",
            "receiving_interface": "recv_iface_name",
        }
        consumers = [
            consumer("onAnnounce", "destination_hash", "HEX_DECODE", "handleAnnounce"),
            *ANNOUNCE_CONSUMERS[1:],
        ]
        result = analyze_module(announce_fixture(payload), consumers, ANNOUNCE_BINDINGS)
        self.assertTrue(
            any(finding.code == "HexEncodedDecodedCallbackPair" for finding in result.findings),
            result.findings,
        )

        direct_payload = dict(payload, destination_hash="destination_hash")
        result = analyze_module(announce_fixture(direct_payload), consumers, ANNOUNCE_BINDINGS)
        self.assertTrue(
            any(finding.code == "ByteReaderContractMismatch" for finding in result.findings),
            result.findings,
        )

    def test_text_required_json_and_persistent_keys_remain_allowed(self):
        source = """
import json

def _hex(value):
    return None

def _snapshot_bytes(value):
    return value

def _lxmf_delivery_callback(message):
    source_hash_snapshot = _snapshot_bytes(message.source_hash)
    destination_hash_snapshot = _snapshot_bytes(message.destination_hash)
    fields_json = json.dumps({"1": _jsonable(message.fields)})
    payload = {
        "hash": _hex(message.hash),
        "source_hash": source_hash_snapshot,
        "destination_hash": destination_hash_snapshot,
        "signature_evidence": _snapshot_bytes(message.packed) if message.packed else None,
        "fields_json": fields_json,
        "content": message.content.decode("utf-8", "replace"),
    }
    _emit(_on_lxmf_delivery, payload)

def register_callbacks(rns_transport, lxmf_router, on_lxmf_delivery):
    global _on_lxmf_delivery
    _on_lxmf_delivery = on_lxmf_delivery
"""
        consumers = [
            consumer("onLxmfDelivery", "hash", "TEXT", "handleLxmfDelivery"),
            consumer("onLxmfDelivery", "source_hash", "DIRECT_BYTES", "handleLxmfDelivery"),
            consumer("onLxmfDelivery", "destination_hash", "DIRECT_BYTES", "handleLxmfDelivery"),
            consumer("onLxmfDelivery", "signature_evidence", "DIRECT_BYTES", "handleLxmfDelivery"),
            consumer("onLxmfDelivery", "fields_json", "TEXT", "handleLxmfDelivery"),
            consumer("onLxmfDelivery", "content", "TEXT", "handleLxmfDelivery"),
        ]
        bindings = [binding("register_callbacks", 2, "onLxmfDelivery")]
        result = analyze_module(source, consumers, bindings)
        self.assertEqual([], result.findings, result.findings)

        # Direct bytes consumed as text/scalar is a contract mismatch.
        mismatched = [consumer("onLxmfDelivery", "source_hash", "TEXT", "handleLxmfDelivery"), *consumers[1:]]
        result = analyze_module(source, mismatched, bindings)
        self.assertTrue(
            any(finding.code == "DirectByteTextConsumerMismatch" for finding in result.findings),
            result.findings,
        )

    def test_new_registered_callback_without_binding_fails_completeness(self):
        source = """
def register_callbacks(rns_transport, lxmf_router, on_announce, on_new_binary):
    global _on_announce, _on_new_binary
    _on_announce = on_announce
    _on_new_binary = on_new_binary
"""
        consumers = [consumer("onAnnounce", "destination_hash", "DIRECT_BYTES")]
        bindings = [binding("register_callbacks", 2, "onAnnounce")]
        result = analyze_module(source, consumers, bindings)
        self.assertTrue(
            any(
                finding.code == "UnboundCallbackParameter" and finding.field == "on_new_binary"
                for finding in result.findings
            ),
            result.findings,
        )

    def test_binding_without_consumer_inventory_fails_completeness(self):
        source = """
def register_callbacks(rns_transport, lxmf_router, on_announce):
    global _on_announce
    _on_announce = on_announce
"""
        result = analyze_module(source, [], [binding("register_callbacks", 2, "onAnnounce")])
        self.assertTrue(
            any(finding.code == "UnclassifiedCallbackContract" for finding in result.findings),
            result.findings,
        )

    def test_unbound_callback_dict_payload_fails(self):
        source = """
def _hex(value):
    return None

def _dispatch_announce(destination_hash):
    payload = {"destination_hash": _hex(destination_hash)}
    _emit(_on_announce, payload)
"""
        result = analyze_module(source, [], [])
        self.assertTrue(
            any(finding.code == "UnboundCallbackDictPayload" for finding in result.findings),
            result.findings,
        )

    def test_hex_reassignment_inside_dispatch_fails_direct_byte_contract(self):
        payload = {
            "destination_hash": "destination_hash",
            "identity_hash": "identity_hash",
            "public_key": "public_key",
            "app_data": "app_data",
            "announce_packet_hash": "announce_packet_hash",
            "aspect": "aspect",
            "hops": "hops",
            "is_path_response": "bool(is_path_response)",
            "receiving_interface": "recv_iface_name",
        }
        source = announce_fixture(payload).replace(
            "    payload = {",
            "    destination_hash = _hex(destination_hash)\n    payload = {",
            1,
        )
        result = analyze_module(source, ANNOUNCE_CONSUMERS, ANNOUNCE_BINDINGS)
        self.assertTrue(
            any(
                finding.code == "HexEncodedDirectByteCallbackField"
                and finding.field == "destination_hash"
                for finding in result.findings
            ),
            result.findings,
        )

    def test_byte_preserving_aliases_remain_direct_bytes(self):
        payload = {
            "destination_hash": "destination_hash",
            "identity_hash": "identity_hash",
            "public_key": "public_key",
            "app_data": "app_data",
            "announce_packet_hash": "announce_packet_hash",
            "aspect": "aspect",
            "hops": "hops",
            "is_path_response": "bool(is_path_response)",
            "receiving_interface": "recv_iface_name",
        }
        source = announce_fixture(payload).replace(
            "    payload = {",
            "    saved_destination = destination_hash\n    destination_hash = saved_destination\n    payload = {",
            1,
        )
        result = analyze_module(source, ANNOUNCE_CONSUMERS, ANNOUNCE_BINDINGS)
        self.assertEqual([], result.findings, result.findings)

    def test_missing_register_callbacks_reports_missing_python_function(self):
        source = """
def _dispatch_announce(destination_hash):
    payload = {"destination_hash": destination_hash}
    _emit(_on_announce, payload)
"""
        consumers = [consumer("onAnnounce", "destination_hash", "DIRECT_BYTES", "handleAnnounce")]
        result = analyze_module(
            source,
            consumers,
            [binding("register_callbacks", 2, "onAnnounce")],
        )
        self.assertTrue(
            any(
                finding.code == "MissingPythonFunction"
                and finding.field == "register_callbacks"
                for finding in result.findings
            ),
            result.findings,
        )

    def test_to_bytes_producer_is_direct_bytes(self):
        source = """
def _dispatch_announce(destination_hash):
    payload = {"destination_hash": destination_hash.to_bytes(16, "big")}
    _emit(_on_announce, payload)

def register_callbacks(rns_transport, lxmf_router, on_announce):
    global _on_announce
    _on_announce = on_announce
"""
        consumers = [consumer("onAnnounce", "destination_hash", "DIRECT_BYTES", "handleAnnounce")]
        result = analyze_module(source, consumers, ANNOUNCE_BINDINGS)
        self.assertEqual([], result.findings, result.findings)

    def test_nullable_snapshot_fallback_remains_direct_bytes(self):
        source = """
def _snapshot_bytes(value):
    return value

def _enqueue_announce(generation, aspect, destination_hash, app_data, packet_hash):
    destination_snapshot = None
    try:
        destination_snapshot = _snapshot_bytes(destination_hash)
        app_data_snapshot = _snapshot_bytes(app_data)
        packet_hash_snapshot = _snapshot_bytes(packet_hash)
    except Exception:
        destination_snapshot = None
        app_data_snapshot = None
        packet_hash_snapshot = None
    queue.put_nowait((generation, aspect, destination_snapshot, None, app_data_snapshot, packet_hash_snapshot, bool(False), None))

def _dispatch_announce(generation, aspect, destination_hash, identity_snapshot, app_data, announce_packet_hash, is_path_response, validation_error=None):
    payload = {"destination_hash": destination_hash, "app_data": app_data}
    _emit(_on_announce, payload)

def register_callbacks(rns_transport, lxmf_router, on_announce):
    global _on_announce
    _on_announce = on_announce
"""
        consumers = [
            consumer("onAnnounce", "destination_hash", "DIRECT_BYTES", "handleAnnounce"),
            consumer("onAnnounce", "app_data", "DIRECT_BYTES", "handleAnnounce"),
        ]
        bindings = [binding("register_callbacks", 2, "onAnnounce")]
        result = analyze_module(source, consumers, bindings)
        self.assertEqual([], result.findings, result.findings)

    def test_local_callback_returned_by_locked_helper_resolves_emit(self):
        payload = {
            "destination_hash": "destination_hash",
            "identity_hash": "identity_hash",
            "public_key": "public_key",
            "app_data": "app_data",
            "announce_packet_hash": "announce_packet_hash",
            "aspect": "aspect",
            "hops": "hops",
            "is_path_response": "bool(is_path_response)",
            "receiving_interface": "recv_iface_name",
        }
        source = announce_fixture(payload)
        source = source.replace(
            "def _dispatch_announce(",
            "def _current_announce_callback(generation):\n"
            "    with lock:\n"
            "        if generation != 0:\n"
            "            return None\n"
            "        return _on_announce\n\n"
            "def _dispatch_announce(",
            1,
        )
        source = source.replace(
            "    _emit(_on_announce, payload)",
            "    callback = _current_announce_callback(generation)\n"
            "    _emit(callback, payload)",
            1,
        )
        result = analyze_module(source, ANNOUNCE_CONSUMERS, ANNOUNCE_BINDINGS)
        self.assertEqual([], result.findings, result.findings)

    def test_local_callback_alias_resolves_emit(self):
        payload = {
            "destination_hash": "destination_hash",
            "identity_hash": "identity_hash",
            "public_key": "public_key",
            "app_data": "app_data",
            "announce_packet_hash": "announce_packet_hash",
            "aspect": "aspect",
            "hops": "hops",
            "is_path_response": "bool(is_path_response)",
            "receiving_interface": "recv_iface_name",
        }
        source = announce_fixture(payload).replace(
            "    _emit(_on_announce, payload)",
            "    selected = _on_announce\n"
            "    _emit(selected, payload)",
            1,
        )
        result = analyze_module(source, ANNOUNCE_CONSUMERS, ANNOUNCE_BINDINGS)
        self.assertEqual([], result.findings, result.findings)


if __name__ == "__main__":
    unittest.main()
