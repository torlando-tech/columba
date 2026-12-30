#!/usr/bin/env python3
# -*- coding: utf-8 -*-

"""
event_bridge.py — the ONE Columba-authored Python module with logic.
====================================================================

Upstream RNS/LXMF fire their callbacks on internal threads that already hold
the GIL. Doing the event fan-out Python-side — translating each event object
into a flat dict of primitives *before* crossing JNI — means exactly one
JNI hop per event instead of one hop per attribute read.

Everything else in this module's package is either upstream wheels or
architecturally-forced RNS.Interface adapters. There is deliberately NO
`rns_*.py` facade: the Kotlin sub-impls in `:rns-backend-py` call upstream
RNS/LXMF directly via PyObject. See this module's CLAUDE.md.

Contract with Kotlin
--------------------
`register_callbacks(...)` is invoked by `PythonRnsRuntime.wireEventBridge`
after the RNS `Reticulum` instance and `LXMRouter` are live, and may be
re-entered when a coincident initializer finds the stack already running.
Re-entry is idempotent: the tracked announce-handler batch is reused and
re-registered instead of stacking fresh handler instances. The `on_*`
arguments are Kotlin objects exposing a single `onEvent(payload)` method
(see `PyEventCallback` on the Kotlin side). Each payload is a `dict` of
JSON-primitive values, with bytes hex-encoded except `signature_evidence`:
original packed LXMF evidence crosses directly as Python bytes to avoid
duplicating potentially large messages as hex strings. The event dict itself
is not JSON-serialized; Kotlin converts that entry directly to ByteArray.

The three per-object callbacks (`on_packet`, `on_link_event`,
`on_lxmf_failure`) are stored and exposed via accessors rather than
registered globally: RNS packet/link callbacks are set per-Destination /
per-Link, and LXMF delivery failure is a per-LXMessage `failed_callback`.
The Kotlin sub-impls attach them at the point they create those objects.
"""

import json
import queue
import signal
import threading
import time

import LXMF
import RNS

# Sideband FIELD_COMMANDS sub-command IDs. NOT in upstream LXMF — these
# are Sideband-specific command identifiers carried inside an LXMF
# FIELD_COMMANDS frame; the wire format is `[{cmd_id: [args...]}, ...]`.
_COMMAND_TELEMETRY_REQUEST = 0x01

# How long collected telemetry entries are kept on the host before
# eviction. Mirrors `release/v0.10.x`'s `telemetry_retention_seconds`
# (24h) — long enough to survive infrequent group-tracker sync cycles,
# short enough that stale fixes don't accumulate forever.
_COLLECTOR_RETENTION_SECONDS = 24 * 60 * 60

# Telemeter encode/decode used to live here (~190 lines of Columba-
# authored Python). It moved to `rns-api/.../util/TelemeterCodec.kt`
# so both backends — Kotlin-native and Python-Chaquopy — share one
# implementation of the Sideband-interop bit-format. The Python tree
# now stays at "ONE Columba-authored file with logic" per
# rns-backend-py's CLAUDE.md slim-Python rule.


# ----------------------------------------------------------------------------
# Android/Chaquopy environment patches. Applied once by PythonRnsRuntime before
# the first RNS.Reticulum() is constructed — see apply_android_env_patches().
# ----------------------------------------------------------------------------

def apply_android_env_patches():
    """Make upstream RNS/LXMF safe to construct off Python's main thread.

    `RNS.Reticulum.__init__` ends by registering SIGINT/SIGTERM handlers via
    `signal.signal()`. Under Chaquopy every RNS call runs on a `Dispatchers.IO`
    thread, and CPython's `signal.signal()` raises
    `ValueError: signal only works in main thread of the main interpreter`
    off the main thread — which aborts `Reticulum.__init__` *after* Transport
    and the interfaces are already up but *before* it returns, so the Kotlin
    side never sees a constructed instance.

    On Android those handlers are dead weight anyway: the process lifecycle is
    owned by the foreground `ReticulumService`, not POSIX signals to the
    embedded interpreter. Shutdown goes through `PythonRnsRuntime.stop()` ->
    `Reticulum.exit_handler()`. So wrap `signal.signal()` to no-op when it
    would raise off-thread, while still honouring it if ever called on the
    main thread. Idempotent.
    """
    if getattr(signal, "_columba_android_patched", False):
        return
    _real_signal = signal.signal

    def _safe_signal(sig, handler):
        try:
            return _real_signal(sig, handler)
        except ValueError:
            # Off the main thread — the handler can't be registered, and
            # SIGINT/SIGTERM are a desktop-shutdown concept that does not
            # apply to an Android foreground-service-hosted interpreter.
            RNS.log(
                "event_bridge: skipped off-main-thread signal handler "
                f"registration for {sig}",
                RNS.LOG_DEBUG,
            )
            return None

    signal.signal = _safe_signal
    signal._columba_android_patched = True

    # Bump TCPConnection.CONNECT_TIMEOUT for the Android RNodeInterface.
    # Upstream hardcodes both to 5.0s as a class constant
    # (RNS/Interfaces/Android/RNodeInterface.py:1871-1872). T-Beam-class
    # RNodes (e.g. T-Beam Supreme on firmware 1.85) running their own
    # WiFi-hosted TCP listener can take 6-10s to SYN+ACK on first
    # connect — slower than upstream's desktop-tuned default, fast
    # enough that 15s is plenty. Without this bump the phone gives up
    # before the T-Beam responds and the interface logs
    # "TCP connection ... could not be established: timed out" on a
    # reachable + listening RNode. Idempotent: re-imports of the
    # interface module reuse the patched class.
    try:
        import RNS.Interfaces.Android.RNodeInterface as _android_rnode_iface
        _android_rnode_iface.TCPConnection.CONNECT_TIMEOUT = 15.0
        _android_rnode_iface.TCPConnection.INITIAL_CONNECT_TIMEOUT = 15.0
    except Exception as e:  # noqa: BLE001
        RNS.log(
            f"event_bridge: failed to bump Android RNodeInterface TCP "
            f"connect timeout (non-fatal): {e}",
            RNS.LOG_WARNING,
        )


# Slot for the KotlinBLEBridge instance. Populated by Kotlin via
# `set_ble_bridge(...)` after the bridge is constructed; consulted by
# `ble_modules.android_ble_driver._get_kotlin_bridge()` at driver start.
# Single-process state, so a module-level reference is sufficient.
_ble_bridge = None


def set_ble_bridge(bridge):
    """Hand a KotlinBLEBridge instance to the Python-side BLE driver.

    Replaces the legacy v0.10.x `reticulum_wrapper.set_ble_bridge` accessor.
    The bridge must be set before the AndroidBLE interface initialises (i.e.
    before `Reticulum()` is constructed) or the driver start path will fail
    with `Failed to get KotlinBLEBridge`.
    """
    global _ble_bridge
    _ble_bridge = bridge


def get_ble_bridge():
    return _ble_bridge


# Slot for the KotlinRNodeBridge instance (Classic SPP / BLE GATT to RNode
# hardware). Populated by Kotlin via `set_rnode_bridge(...)` at runtime
# start, consulted by `columba_rnode_interface.ColumbaRNodeInterface.
# _get_kotlin_bridge()` when the interface's connection initialiser runs.
# Replaces the legacy v0.10.x `reticulum_wrapper.kotlin_rnode_bridge`
# accessor — the dual-build's slim-Python rule has no reticulum_wrapper to
# hold instance state.
#
# USB-serial RNode connections use a separate slot in `usb_bridge.py`
# (set_usb_bridge / get_usb_bridge) — the two bridge surfaces have different
# constructor / method shapes so they're kept separate rather than wrapped.
_rnode_bridge = None

# Live ColumbaRNodeInterface instances, keyed by the Python attribute `name`.
# One provider-owned source of truth for RNode battery/availability: Kotlin
# reads this registry instead of enumerating Transport.interfaces, which used
# to run for TCP/BLE-only setups with no RNode configured.
_rnode_interfaces = {}
_rnode_available = False
_rnode_registry_lock = threading.RLock()

def register_rnode_interface(interface):
    try:
        name = getattr(interface, "name", None)
    except Exception:
        name = None
    if name is None:
        return
    with _rnode_registry_lock:
        _rnode_interfaces[str(name)] = interface
        _publish_rnode_availability_locked()

def unregister_rnode_interface(interface):
    try:
        name = getattr(interface, "name", None)
    except Exception:
        name = None
    if name is None:
        return
    with _rnode_registry_lock:
        if _rnode_interfaces.get(str(name)) is interface:
            del _rnode_interfaces[str(name)]
        _publish_rnode_availability_locked()

def rnode_interface_online_changed():
    _publish_rnode_availability()

def _rnode_is_live(interface):
    try:
        return bool(getattr(interface, "online", False)) and not bool(
            getattr(interface, "detached", False)
        )
    except Exception:
        return False

def _rnode_registry_available():
    for interface in list(_rnode_interfaces.values()):
        if _rnode_is_live(interface):
            return True
    return False

def _publish_rnode_availability_locked():
    global _rnode_available
    available = _rnode_registry_available()
    if available == _rnode_available:
        return
    _rnode_available = available
    _emit(_on_rnode_availability, {"available": available})


def _publish_rnode_availability():
    with _rnode_registry_lock:
        _publish_rnode_availability_locked()

def _reset_rnode_registry():
    with _rnode_registry_lock:
        _rnode_interfaces.clear()
        _publish_rnode_availability_locked()

def get_rnode_battery():
    """Return an online registered RNode's battery percent, or None.

    Reads only the registry of Columba RNode interfaces, never enumerating
    RNS.Transport.interfaces. Offline interfaces stay registered for removal
    bookkeeping, but their stale last frame must not surface while another RNode
    is online (or while availability is false). An online interface with no
    frame yet returns None -> the Kotlin absent sentinel (-1) while availability
    remains true, preserving "unknown firmware value" polling.
    """
    with _rnode_registry_lock:
        interfaces = list(_rnode_interfaces.values())
    for interface in interfaces:
        if not _rnode_is_live(interface):
            continue
        try:
            getter = getattr(interface, "get_battery", None)
            if getter is None:
                return None
            value = getter()
            if value is None:
                return None
            return int(value)
        except Exception:
            return None
    return None

def set_rnode_bridge(bridge):
    """Hand a `KotlinRNodeBridge` (or compatible duck-typed bridge exposing
    `connect(deviceName, mode)` / `disconnect()` / `writeSync(bytes)` /
    `read(): ByteArray` / `getRssi()` / `isConnected()`) to the Python-side
    RNode interface."""
    global _rnode_bridge
    _rnode_bridge = bridge


def get_rnode_bridge():
    return _rnode_bridge


def _local_display_label(cls, iface, raw):
    """Mirror Kotlin formatLocalInterfaceLabel for the targeted lookup."""
    def optional_attr(name):
        try:
            value = getattr(iface, name, None)
        except Exception:
            return None
        return None if value is None else str(value)

    if cls == "LocalServerInterface":
        socket_path = optional_attr("socket_path")
        bind_port = optional_attr("bind_port")
        cleaned_socket = (
            socket_path.replace("\u0000", "") if socket_path is not None else None
        )
        if cleaned_socket is None or cleaned_socket.strip() == "" or cleaned_socket == "None":
            cleaned_socket = None
        if cleaned_socket:
            endpoint = f"unix:{cleaned_socket}"
        elif bind_port is not None and bind_port.strip() != "" and bind_port != "None":
            endpoint = f"TCP {bind_port}"
        else:
            endpoint = "TCP 37428"
        return f"Shared Instance @ {endpoint}", "Shared Instance (host)"
    target_ip = optional_attr("target_ip")
    target_port = optional_attr("target_port")
    ip = target_ip if target_ip is not None and target_ip.strip() != "" and target_ip != "None" else None
    port = target_port if target_port is not None and target_port.strip() != "" and target_port != "None" else None
    if ip is not None and port is not None:
        endpoint = f"{ip}:{port}"
    elif port is not None:
        endpoint = f"port {port}"
    else:
        endpoint = raw
    return f"Client @ {endpoint}", "Shared Instance (client)"


_STATS_TOTAL_KEYS = (
    "rxb", "txb", "rxs", "txs",
    "arxb", "atxb", "arxs", "atxs", "arxf", "atxf",
    "rxpps", "txpps", "rxpkts", "txpkts",
)
_LOCAL_STATS_TYPES = {"LocalServerInterface", "LocalClientInterface"}


def _stats_reticulum_instance():
    """Return the live owner-aware Reticulum instance, if one exists."""
    reticulum = getattr(RNS, "Reticulum", None)
    getter = getattr(reticulum, "get_instance", None)
    if not callable(getter):
        return None
    try:
        return getter()
    except Exception:
        return None


def _stats_hash(value):
    if value is None:
        return None
    if isinstance(value, (bytes, bytearray)):
        return bytes(value).hex()
    return str(value)


def _stats_text(value):
    if value is None:
        return None
    text = str(value)
    return text if text and text != "None" else None


def _stats_live_interfaces(instance):
    """Index local objects only for fields absent from RNS's stats rows.

    This is deliberately not used for shared clients: their local Transport
    interfaces are loopback clients, not the remote owner's interfaces.
    """
    if getattr(instance, "is_connected_to_shared_instance", False):
        return {}
    try:
        interfaces = list(getattr(RNS.Transport, "interfaces", []) or [])
    except Exception:
        return {}
    live = {}
    for iface in interfaces:
        try:
            interface_hash = _stats_hash(iface.get_hash())
            if interface_hash:
                live[interface_hash] = iface
        except Exception:
            continue
    return live


def _stats_rate_fields(row, iface):
    """Project RNS bit/s rates and separately record whether they are valid.

    Reticulum's serializer uses zero when current_*_speed was never populated.
    Top-level embedded objects let us inspect that attribute directly. For a
    shared client, only top-level non-local rows are eligible for RNS's rate
    counter; spawned children and local shared rows retain an unavailable
    indication rather than turning an unsupported zero into a measurement.
    """
    fields = {}
    direct_rate_count = 0
    for value_key, attribute, available_key in (
        ("rxs", "current_rx_speed", "rx_rate_available"),
        ("txs", "current_tx_speed", "tx_rate_available"),
    ):
        value = row.get(value_key)
        available = False
        if iface is not None:
            try:
                current = getattr(iface, attribute)
                if current is not None:
                    value = current
                    available = True
            except Exception:
                available = False
        elif (
            not row.get("parent_interface_hash")
            and row.get("type") not in _LOCAL_STATS_TYPES
            and value is not None
        ):
            # RNS's RPC row has no per-attribute validity flag. Its counter
            # loop only updates eligible top-level rows; preserve a measured
            # zero while marking spawned/local rows unavailable.
            available = True
        if available and value is not None:
            try:
                fields[value_key] = float(value)
                direct_rate_count += 1
            except (TypeError, ValueError):
                available = False
        fields[available_key] = available
    if direct_rate_count == 2:
        fields["rate_source"] = "rns_direct"
    elif direct_rate_count == 1:
        fields["rate_source"] = "mixed"
    else:
        fields["rate_source"] = "unsupported"
    return fields


def _stats_display_name(row, iface):
    class_name = _stats_text(row.get("type"))
    if class_name is None and iface is not None:
        class_name = type(iface).__name__
    raw_name = _stats_text(row.get("short_name")) or _stats_text(row.get("name")) or ""
    if iface is not None and class_name in _LOCAL_STATS_TYPES:
        return _local_display_label(class_name, iface, raw_name)[0]
    return raw_name


def _stats_project_row(row, iface):
    class_name = _stats_text(row.get("type"))
    if class_name is None and iface is not None:
        class_name = type(iface).__name__
    raw_name = _stats_text(row.get("short_name")) or _stats_text(row.get("name")) or ""
    display_type = class_name or ""
    if class_name == "LocalServerInterface":
        display_type = "Shared Instance (host)"
    elif class_name == "LocalClientInterface":
        display_type = "Shared Instance (client)"
    projected = {
        "name": _stats_display_name(row, iface),
        "short_name": raw_name,
        "type": display_type,
        "interface_class": class_name or "",
        "is_rnode": bool(class_name and class_name.endswith("RNodeInterface")),
    }
    interface_hash = _stats_hash(row.get("hash"))
    if interface_hash:
        projected["hash"] = interface_hash
    if row.get("status") is not None:
        projected["online"] = bool(row["status"])
    for source, target in (("rxb", "rx_bytes"), ("txb", "tx_bytes")):
        if row.get(source) is not None:
            try:
                projected[target] = int(row[source])
            except (TypeError, ValueError):
                projected["counters_available"] = False
    parent_hash = _stats_hash(row.get("parent_interface_hash"))
    if parent_hash:
        projected["parent_hash"] = parent_hash
    if row.get("mode") is not None:
        projected["mode"] = row["mode"]
    projected.update(_stats_rate_fields(row, iface))

    # These fields are not in Reticulum's public stats rows. Read them only
    # from the matching embedded object; never substitute a shared client's
    # loopback objects for the remote owner.
    if iface is not None:
        try:
            if hasattr(iface, "OUT"):
                projected["can_send"] = bool(iface.OUT)
        except Exception:
            pass
        try:
            reason = getattr(iface, "status_reason", None)
            projected["status_reason"] = "" if reason is None else str(reason)
        except Exception:
            pass
        if class_name == "ColumbaRNodeInterface":
            try:
                battery = iface.get_battery()
                if battery is not None and 0 <= int(battery) <= 100:
                    projected["battery"] = int(battery)
            except Exception:
                pass
    return projected


def _stats_collect_snapshot(instance):
    if instance is None:
        raise ValueError("Reticulum is not running")
    stats = instance.get_interface_stats()
    if not isinstance(stats, dict) or not isinstance(stats.get("interfaces"), list):
        raise ValueError("Reticulum returned no interface stats")
    live = _stats_live_interfaces(instance)
    rows = [
        _stats_project_row(row, live.get(_stats_hash(row.get("hash"))))
        for row in stats["interfaces"]
        if isinstance(row, dict)
    ]
    by_hash = {row["hash"]: row for row in rows if row.get("hash")}
    for row in rows:
        parent = by_hash.get(row.get("parent_hash"))
        row["parent_name"] = (
            (parent.get("short_name") or parent.get("name") or "")
            if parent is not None
            else ""
        )
    totals = {}
    for key in _STATS_TOTAL_KEYS:
        if key not in stats:
            continue
        value = stats[key]
        if isinstance(value, (bool, int, float)) or value is None:
            totals[key] = value
    return {
        "observed_at_ms": int(time.time() * 1000),
        "source_scope": (
            "shared_client"
            if getattr(instance, "is_connected_to_shared_instance", False)
            else (
                "shared_host"
                if getattr(instance, "is_shared_instance", False)
                else "embedded"
            )
        ),
        "transport_enabled": bool("transport_id" in stats or "transport_uptime" in stats),
        "interfaces": rows,
        "totals": totals,
    }


def serialize_interface_stats_snapshot():
    """Return one projected, owner-aware RNS stats snapshot as JSON.

    Only the fields consumed by Columba cross Chaquopy. In particular, the
    complete upstream dictionary, RPC keys, and local service credentials are
    never serialized. An error object distinguishes failed owner RPC from a
    successful empty interface list.
    """
    try:
        return json.dumps(_stats_collect_snapshot(_stats_reticulum_instance()))
    except Exception:
        return json.dumps({"error": "Reticulum interface stats unavailable"})


def serialize_path_table():
    """Return an allowlisted owner path table for shared-client readers."""
    try:
        instance = _stats_reticulum_instance()
        if instance is None:
            raise ValueError("Reticulum is not running")
        entries = instance.get_path_table()
        if not isinstance(entries, list):
            raise ValueError("Reticulum returned no path table")
        paths = []
        for entry in entries:
            if not isinstance(entry, dict):
                continue
            destination_hash = _stats_hash(entry.get("hash"))
            if not destination_hash:
                continue
            hops = entry.get("hops")
            try:
                hops = int(hops) if hops is not None else None
            except (TypeError, ValueError):
                hops = None
            paths.append({
                "hash": destination_hash,
                "hops": hops,
                "interface": _stats_text(entry.get("interface")),
            })
        return json.dumps({"paths": paths})
    except Exception:
        return json.dumps({"error": "Reticulum path table unavailable"})


def serialize_next_hop_interface_name(destination_hash_hex):
    """Resolve a next-hop name through the owner, never a local loopback."""
    try:
        instance = _stats_reticulum_instance()
        if instance is None:
            raise ValueError("Reticulum is not running")
        destination_hash = bytes.fromhex(destination_hash_hex)
        if getattr(instance, "is_connected_to_shared_instance", False):
            value = instance.get_next_hop_if_name(destination_hash)
        else:
            value = str(RNS.Transport.next_hop_interface(destination_hash))
        return json.dumps({"name": _stats_text(value)})
    except Exception:
        return json.dumps({"error": "Reticulum next-hop lookup unavailable"})


def serialize_transport_enabled():
    """Project owner transport state without exposing the stats dictionary."""
    try:
        instance = _stats_reticulum_instance()
        if instance is None:
            raise ValueError("Reticulum is not running")
        if getattr(instance, "is_connected_to_shared_instance", False):
            stats = instance.get_interface_stats()
            if not isinstance(stats, dict):
                raise ValueError("Reticulum returned no transport state")
            enabled = bool("transport_id" in stats or "transport_uptime" in stats)
        else:
            enabled = bool(RNS.Reticulum.transport_enabled())
        return json.dumps({"transport_enabled": enabled})
    except Exception:
        return json.dumps({"error": "Reticulum transport state unavailable"})


def serialize_transport_diagnostics():
    """Project table counts through the owner for the debug-info call."""
    try:
        instance = _stats_reticulum_instance()
        if instance is None:
            raise ValueError("Reticulum is not running")
        if getattr(instance, "is_connected_to_shared_instance", True):
            path_table = instance.get_path_table()
            announce_table = instance.get_rate_table()
            link_count = instance.get_link_count()
        else:
            path_table = RNS.Transport.path_table
            announce_table = RNS.Transport.announce_table
            link_count = RNS.Transport.link_count()
        return json.dumps({
            "path_table_size": len(path_table),
            "announce_table_size": len(announce_table),
            "link_table_size": int(link_count),
        })
    except Exception:
        return json.dumps({"error": "Reticulum transport diagnostics unavailable"})


def _stats_targeted_from_snapshot(snapshot, interface_name):
    """Project one row from an owner snapshot without another RPC."""
    for row in snapshot["interfaces"]:
        if row.get("name") != interface_name:
            continue
        stats = {
            "online": bool(row.get("online", False)),
            "rxb": int(row.get("rx_bytes", 0)),
            "txb": int(row.get("tx_bytes", 0)),
        }
        for key in ("rxs", "txs", "rx_rate_available", "tx_rate_available", "rate_source"):
            if key in row:
                stats[key] = row[key]
        match = {
            "className": row.get("interface_class") or row.get("type", ""),
            "rawName": row.get("short_name") or row.get("name") or "",
            "stats": stats,
        }
        if row.get("hash"):
            match["hash"] = row["hash"]
        return json.dumps({
            "matches": [match],
            "observed_at_ms": snapshot["observed_at_ms"],
            "source_scope": snapshot["source_scope"],
        })
    return None


def serialize_interface_stats(interface_name):
    """Serialize the first valid matching interface's targeted stats.

    Walks RNS.Transport.interfaces in order, comparing normal raw names and
    local shared-instance display aliases with the same label rules as
    collectInterfaces(). Required stats are read only after a candidate matches
    and are read once; malformed candidates are skipped so a later duplicate
    label can still win. Optional local fields never fail a candidate. Stops at
    the first valid match instead of enumerating stats for every interface.
    Returns None when no valid candidate matches.
    """
    instance = _stats_reticulum_instance()
    observed_at_ms = int(time.time() * 1000)
    if instance is not None and getattr(instance, "is_connected_to_shared_instance", False):
        try:
            snapshot = _stats_collect_snapshot(instance)
        except Exception:
            return json.dumps({"error": "Reticulum interface stats unavailable"})
        return _stats_targeted_from_snapshot(snapshot, interface_name)
    try:
        interfaces = list(getattr(RNS.Transport, "interfaces", []) or [])
    except Exception:
        return None
    local_prefix = interface_name.startswith("Shared Instance @ ") or interface_name.startswith("Client @ ")
    for iface in interfaces:
        try:
            cls = type(iface).__name__
        except Exception:
            continue
        is_local = cls in ("LocalServerInterface", "LocalClientInterface")
        if is_local and not local_prefix:
            continue
        try:
            raw = getattr(iface, "name", None)
        except Exception:
            continue
        if raw is None:
            continue
        raw = str(raw)
        if is_local:
            display, _ = _local_display_label(cls, iface, raw)
        else:
            display = raw
        if display != interface_name:
            continue
        try:
            online = getattr(iface, "online")
            rxb = getattr(iface, "rxb")
            txb = getattr(iface, "txb")
            if online is None or rxb is None or txb is None:
                raise ValueError("required interface stats missing")
            stats = {"online": bool(online), "rxb": int(rxb), "txb": int(txb)}
            for value_key, attribute, available_key in (
                ("rxs", "current_rx_speed", "rx_rate_available"),
                ("txs", "current_tx_speed", "tx_rate_available"),
            ):
                try:
                    current = getattr(iface, attribute)
                except Exception:
                    continue
                if current is not None:
                    stats[value_key] = float(current)
                    stats[available_key] = True
        except Exception:
            continue
        row = {"className": cls, "rawName": raw, "stats": stats}
        try:
            interface_hash = _stats_hash(iface.get_hash())
            if interface_hash:
                row["hash"] = interface_hash
        except Exception:
            pass
        if is_local:
            for attr in ("bind_port", "socket_path", "target_ip", "target_port"):
                try:
                    value = getattr(iface, attr, None)
                    row[attr] = None if value is None else str(value)
                except Exception:
                    row[attr] = None
        return json.dumps({
            "matches": [row],
            "observed_at_ms": observed_at_ms,
            "source_scope": "embedded",
        })
    return None

def reconnect_rnode_interfaces():
    """Re-arm every live Columba RNode interface after a presence/UI trigger.

    The Python interface owns a reconnect supervisor that can be parked in a
    backoff after a radio left BLE range for hours. `restart_reconnect()` clears
    the pairing/hardware latches and wakes it; it is a no-op for online
    interfaces so a presence event cannot tear down a working link.
    Returns the number of interfaces re-armed (useful in logs/tests).
    """
    rearmed = 0
    for interface in list(RNS.Transport.interfaces):
        if type(interface).__name__ != "ColumbaRNodeInterface":
            continue
        restart = getattr(interface, "restart_reconnect", None)
        if restart is None:
            continue
        try:
            restart()
            rearmed += 1
        except Exception as e:  # noqa: BLE001
            RNS.log(f"Failed to re-arm RNode interface {interface}: {e}", RNS.LOG_ERROR)
    return rearmed


def deploy_bundled_interfaces(storage_path):
    """Materialise bundled custom-interface .py files into RNS's configdir
    `interfaces/` (and `interfaces/drivers/`) before `Reticulum()` is built.

    `RNS.Transport.find_interfaces()` discovers external interface modules by
    scanning the filesystem under `<configdir>/interfaces/<type>.py`. Under
    Chaquopy the BLE adapter sources live inside the APK (as `ble_modules` and
    `ble_reticulum` packages), so RNS can't see them unless we extract bytes
    with `pkgutil.get_data` and write them to the configdir first.

    Ports the v0.10.x `_deploy_*` block from `reticulum_wrapper.initialize()`.
    Idempotent — safe to call on every start. Failures are logged but
    non-fatal: if BLE can't be deployed, the user's other interfaces still
    come up.
    """
    import os
    import pkgutil
    import sys

    interfaces_dir = os.path.join(storage_path, "interfaces")
    drivers_dir = os.path.join(interfaces_dir, "drivers")
    os.makedirs(drivers_dir, exist_ok=True)

    # RNS loads external interface modules via `exec()` against a synthesised
    # namespace, so they rely on `sys.path` to resolve sibling imports like
    # `from BLEInterface import BLEInterface` in AndroidBLE.py. Add the
    # interfaces dir up-front rather than relying on AndroidBLE.py's
    # self-bootstrap (which has a HOME-env fallback hardcoded to the
    # legacy v0.10.x package name).
    if interfaces_dir not in sys.path:
        sys.path.insert(0, interfaces_dir)

    # (package, resource, dest_filename). The resource → dest rename for
    # android_ble_interface.py → AndroidBLE.py matches the config-file
    # `type = AndroidBLE` line (see RnsConfigFile.kt) — RNS resolves the
    # type to a file of that name and the matching class inside it.
    plan = [
        ("ble_reticulum", "bluetooth_driver.py", interfaces_dir, "bluetooth_driver.py"),
        ("ble_reticulum", "linux_bluetooth_driver.py", interfaces_dir, "linux_bluetooth_driver.py"),
        ("ble_reticulum", "BLEFragmentation.py", interfaces_dir, "BLEFragmentation.py"),
        ("ble_reticulum", "BLEGATTServer.py", interfaces_dir, "BLEGATTServer.py"),
        ("ble_reticulum", "BLEInterface.py", interfaces_dir, "BLEInterface.py"),
        ("ble_modules", "android_ble_interface.py", interfaces_dir, "AndroidBLE.py"),
        ("ble_modules", "android_ble_driver.py", drivers_dir, "android_ble_driver.py"),
        # ColumbaRNodeInterface deployment is handled separately below the
        # loop — it lives at the top level of the slim Python tree (not
        # inside a package) so `pkgutil.get_data` can't reach it. We read
        # the module's __file__ post-import instead.
    ]

    # Drivers package marker — AndroidBLE.py imports from drivers.android_ble_driver.
    init_path = os.path.join(drivers_dir, "__init__.py")
    if not os.path.exists(init_path):
        with open(init_path, "w") as f:
            f.write("# Drivers package\n")

    for package, resource, dest_dir, dest_name in plan:
        dest = os.path.join(dest_dir, dest_name)
        try:
            data = pkgutil.get_data(package, resource)
            if data is None:
                RNS.log(
                    f"event_bridge: pkgutil.get_data({package!r}, {resource!r}) returned None — skipping",
                    RNS.LOG_WARNING,
                )
                continue
            with open(dest, "wb") as f:
                f.write(data)
        except Exception as e:  # noqa: BLE001
            RNS.log(
                f"event_bridge: failed to deploy {package}/{resource} → {dest}: {e}",
                RNS.LOG_ERROR,
            )

    # ColumbaRNodeInterface — Columba-authored RNS.Interface subclass that
    # speaks KISS to RNode LoRa hardware over Bluetooth Classic/BLE/USB.
    # The interface module sits at the top level of the slim Python tree
    # rather than inside a package because it doesn't depend on a sibling
    # package (unlike ble_modules.android_ble_driver), so `pkgutil.get_data`
    # (which needs a package as its first arg) can't reach it.
    #
    # Use `inspect.getsource()` which delegates to the module's loader's
    # `get_source()` (PEP 302) — works for both filesystem-imported modules
    # and Chaquopy's in-zip AssetFinder loader (whose __file__ points into
    # the app.imy archive and is not open()-able with the regular file API).
    # An earlier attempt to use open(__file__) silently failed because the
    # zip path is a synthetic location; the .pyc gets cached on disk but the
    # source never does. Stick with the loader API.
    #
    # The destination is renamed snake_case → PascalCase
    # (columba_rnode_interface.py → ColumbaRNodeInterface.py) so it matches
    # the `type = ColumbaRNodeInterface` directive emitted by RnsConfigFile.
    # Failure is logged but non-fatal: BLE/USB RNode support is degraded,
    # the rest of the stack still comes up. Bumped to LOG_NOTICE +
    # unconditional print so the success/failure is visible in `python.
    # stdout` even before RNS's logfile machinery is up (deploy runs before
    # Reticulum()).
    import inspect
    import traceback
    try:
        import columba_rnode_interface as _crni_mod
        src = inspect.getsource(_crni_mod)
        dest = os.path.join(interfaces_dir, "ColumbaRNodeInterface.py")
        with open(dest, "w") as f:
            f.write(src)
        RNS.log(
            f"event_bridge: deployed ColumbaRNodeInterface.py "
            f"({len(src)} bytes) to {dest}",
            RNS.LOG_NOTICE,
        )
        print(
            f"event_bridge: deployed ColumbaRNodeInterface.py "
            f"({len(src)} bytes)",
            flush=True,
        )
    except Exception as e:  # noqa: BLE001
        RNS.log(
            f"event_bridge: failed to deploy ColumbaRNodeInterface.py: {e}",
            RNS.LOG_ERROR,
        )
        print(
            f"event_bridge: FAILED to deploy ColumbaRNodeInterface.py: {e}",
            flush=True,
        )
        traceback.print_exc()


def install_rns_guards():
    """Keep a busy AutoInterface data port from killing the whole service.

    Upstream RNS calls `RNS.panic()` (os._exit) when a built-in interface fails
    to initialise. AutoInterface binds its data port (42671) per adopted
    interface in `final_init()` without SO_REUSEADDR, and on Android that port
    lies inside the kernel's ephemeral range, so any process — another RNS app,
    or the telephony stack (seen on a VoWiFi phone, uid radio) — can be holding
    it. `SharedInstanceProbe.isAutoInterfaceUsable()` checks before start, but
    the holder can appear between the probe and the bind.

    `final_init()` already detaches the interface before re-raising, so on
    EADDRINUSE we log and leave AutoInterface offline instead of letting the
    exception reach `RNS.panic()`. Any other error still propagates. Idempotent.
    """
    import errno
    from RNS.Interfaces.AutoInterface import AutoInterface

    if getattr(AutoInterface.final_init, "_columba_guarded", False):
        return
    original = AutoInterface.final_init

    def guarded_final_init(self):
        try:
            return original(self)
        except OSError as e:
            if e.errno != errno.EADDRINUSE:
                raise
            self.online = False
            RNS.log(
                f"{self}: data port {getattr(self, 'data_port', '?')} is held by another process "
                f"({e}); AutoInterface stays offline, other interfaces are unaffected",
                RNS.LOG_ERROR,
            )

    guarded_final_init._columba_guarded = True
    AutoInterface.final_init = guarded_final_init


def reset_reticulum_for_restart():
    """Reset RNS.Reticulum + RNS.Transport process-global state so a fresh
    Reticulum() can be constructed after a stop — Columba's "Apply & Restart".

    RNS is built as a desktop daemon: Reticulum and Transport keep singleton +
    global state in class attributes and never reset them (the OS process is
    expected to exit). Columba restarts the RNS stack in-process, so without
    this:
      - the second `Reticulum()` raises
        `OSError("Attempt to reinitialise Reticulum, when it was already
        running")` because `Reticulum.__instance` is still set;
      - `LXMRouter.register_delivery_identity()` raises
        `KeyError("Attempt to register an already registered destination")`
        because `Transport.destinations` still holds the first run's delivery
        destination.

    This ports the RNS-state-clearing step of `release/v0.10.x`'s
    `reticulum_wrapper.shutdown()` — the validated reference. Every attribute is
    `hasattr`/`getattr`-guarded so it stays correct across RNS versions. Call
    from `PythonRnsRuntime.stop()` AFTER `Reticulum.exit_handler()` (which has
    already detached interfaces + persisted path data). RNS daemon threads are
    not stopped here — they exit their loops once `Transport._should_run` is
    False (set by `exit_handler()`); a fresh `Reticulum()` starts new ones.
    """
    # Use raw print + sys.stdout flush so the diagnostic always reaches
    # logcat even if RNS.log was monkey-patched or the loglevel got reset.
    import sys
    print("event_bridge.reset: ENTER", flush=True)
    sys.stdout.flush()

    reticulum = RNS.Reticulum
    transport = RNS.Transport

    iface_count = len(getattr(transport, "interfaces", []) or [])
    print(f"event_bridge.reset: transport.interfaces has {iface_count} entries", flush=True)
    sys.stdout.flush()

    # Explicit interface socket close BEFORE clearing the registry.
    # Upstream RNS's AutoInterface.detach() only flips boolean flags
    # (AutoInterface.py:644) — UDPServer sockets keep the IPv6
    # link-local multicast bind. Without this, the next Reticulum()
    # hits `OSError: [Errno 98] Address already in use` and the whole
    # service crash-loops. Best-effort per interface; iterates a snapshot
    # of the current registry so a half-broken interface can't take down
    # the cleanup loop.
    interfaces_snapshot = list(getattr(transport, "interfaces", []) or [])
    print(f"event_bridge.reset: iterating {len(interfaces_snapshot)} interface(s)", flush=True)
    for idx, iface in enumerate(interfaces_snapshot):
        attrs = [
            a for a in (
                "interface_servers", "discovery_socket",
                "unicast_discovery_socket", "announce_socket",
                "socket", "server",
            ) if getattr(iface, a, None) is not None
        ]
        print(
            f"event_bridge.reset: [{idx}] {iface.__class__.__name__} "
            f"detached={getattr(iface, 'detached', None)} online={getattr(iface, 'online', None)} "
            f"socket_attrs={attrs}",
            flush=True,
        )
        # AutoInterface: dict of ifname -> socketserver.UDPServer
        servers = getattr(iface, "interface_servers", None)
        if isinstance(servers, dict):
            print(f"event_bridge.reset: [{idx}] interface_servers has {len(servers)} entries: {list(servers.keys())}", flush=True)
            for ifname, server in list(servers.items()):
                try:
                    server.shutdown()
                    print(f"event_bridge.reset: [{idx}] shutdown UDPServer on {ifname}", flush=True)
                except Exception as e:  # noqa: BLE001
                    print(f"event_bridge.reset: [{idx}] UDPServer.shutdown on {ifname} FAILED: {type(e).__name__}: {e}", flush=True)
                try:
                    server.server_close()
                    print(f"event_bridge.reset: [{idx}] server_close UDPServer on {ifname} (closed socket)", flush=True)
                except Exception as e:  # noqa: BLE001
                    print(f"event_bridge.reset: [{idx}] UDPServer.server_close on {ifname} FAILED: {type(e).__name__}: {e}", flush=True)
            servers.clear()
        # AutoInterface also opens a peer-discovery socket on most platforms.
        for sock_attr in ("discovery_socket", "unicast_discovery_socket", "announce_socket"):
            sock = getattr(iface, sock_attr, None)
            if sock is not None:
                try:
                    sock.close()
                    print(f"event_bridge.reset: [{idx}] closed {sock_attr}", flush=True)
                except Exception as e:  # noqa: BLE001
                    print(f"event_bridge.reset: [{idx}] {sock_attr}.close FAILED: {type(e).__name__}: {e}", flush=True)
        # Generic interface socket-close — TCP/UDP interfaces expose
        # `.socket` (single socket) or `.server` (socketserver). Defensive
        # close so a future interface type doesn't reintroduce this bug.
        for sock_attr in ("socket", "server"):
            sock = getattr(iface, sock_attr, None)
            if sock is None:
                continue
            close = getattr(sock, "close", None) or getattr(sock, "server_close", None)
            if callable(close):
                try:
                    close()
                except Exception as e:  # noqa: BLE001
                    RNS.log(
                        f"event_bridge: {sock_attr}.close failed: {e}",
                        RNS.LOG_DEBUG,
                    )

    # Shared-instance TCP listener (port 37428). When share_instance=yes,
    # upstream's LocalServerInterface binds via BackboneInterface.add_listener,
    # which stashes the listening socket in the *global*
    # BackboneInterface.listener_filenos dict — NOT in an interface's .socket /
    # .server attribute, so the per-interface close loop above never sees it.
    # That socket is normally closed by exit_handler() ->
    # Transport.detach_interfaces() -> BackboneInterface.deregister_listeners();
    # but PythonRnsRuntime.stop() swallows exit_handler() failures, and if it
    # threw before detach the 37428 listener leaks. A leaked listener makes the
    # NEXT in-process start()'s SharedInstanceProbe connect to our OWN socket
    # and silently demote us from host to client (self-detection). Close it here
    # unconditionally — reset_reticulum_for_restart() runs in stop()'s own
    # runCatching, independent of exit_handler(). Idempotent: deregister_listeners()
    # no-ops once listener_filenos is already cleared (the normal exit_handler()
    # path), so this only has an effect when exit_handler() failed to run it.
    try:
        import RNS.Interfaces.BackboneInterface as _backbone
        _backbone.BackboneInterface.deregister_listeners()
        print("event_bridge.reset: deregistered BackboneInterface listeners (shared-instance 37428)", flush=True)
    except Exception as e:  # noqa: BLE001
        print(f"event_bridge.reset: BackboneInterface.deregister_listeners FAILED: {type(e).__name__}: {e}", flush=True)

    # Reticulum singleton + one-shot exit guards. Without the __instance reset
    # the next Reticulum() raises OSError; without the *_ran resets a second
    # exit_handler() would no-op and skip interface detach + persist.
    reticulum._Reticulum__instance = None
    reticulum._Reticulum__exit_handler_ran = False
    reticulum._Reticulum__interface_detach_ran = False

    # Transport global state. `owner` + the registries below are what make a
    # second Reticulum() / register_delivery_identity() fail if left stale.
    if hasattr(transport, "owner"):
        transport.owner = None
    for attr in (
        "interfaces",
        "local_client_interfaces",
        "local_client_rssi_cache",
        "local_client_snr_cache",
        "local_client_q_cache",
        "destinations",
        "destination_table",
        "announce_table",
        "held_announces",
        "announce_handlers",
    ):
        container = getattr(transport, attr, None)
        if container is not None:
            try:
                container.clear()
            except Exception as e:  # noqa: BLE001 — best-effort per-attr
                RNS.log(
                    f"event_bridge: couldn't clear Transport.{attr}: {e}",
                    RNS.LOG_DEBUG,
                )

    # RNS 1.6.1 emits network stamps by default, so announces and path
    # requests are queued on Transport.stamp_queues and drained by a
    # class-level worker thread. Those entries hold Destination objects
    # from the previous run; a stop mid-stamp leaves them queued, and the
    # next run's worker would emit announces for the dead instance. Drop
    # the queued jobs (the queue object itself is reused) and forget a
    # worker that has already exited, so ensure_stamper() starts a new one.
    # hasattr-guarded: 1.6.0 had the queue but never populated it.
    stamp_queues = getattr(transport, "stamp_queues", None)
    if stamp_queues is not None:
        try:
            with stamp_queues._cond:
                for queue in stamp_queues._queues:
                    queue.clear()
        except Exception as e:  # noqa: BLE001 — best-effort
            RNS.log(
                f"event_bridge: couldn't clear Transport.stamp_queues: {e}",
                RNS.LOG_DEBUG,
            )

    stamper_thread = getattr(transport, "stamper_thread", None)
    if stamper_thread is not None and not stamper_thread.is_alive():
        transport.stamper_thread = None

    _reset_rnode_registry()

    import gc

    gc.collect()
    RNS.log("event_bridge: reset Reticulum + Transport state for restart", RNS.LOG_DEBUG)


# ----------------------------------------------------------------------------
# Module-level callback storage. Populated by register_callbacks().
# ----------------------------------------------------------------------------
_on_announce = None
_on_packet = None
_on_link_event = None
_on_lxmf_delivery = None
_on_lxmf_failure = None
_on_rnode_availability = None

_rns_transport = None
_lxmf_router = None
_announce_handlers = []
# Guards announce-handler reconciliation in register_callbacks and teardown in
# deregister_callbacks. Two concurrent registrations (the :reticulum service
# self-init racing the UI init) must not both create fresh handlers for an
# aspect missing from the tracked batch, and a rewire must not install handlers
# while teardown is fencing the generation. The lock also keeps the teardown
# drain ordered after handler retirement, so late callback invocations cannot
# enqueue work against the replacement stack.
_announce_registration_lock = threading.RLock()

_fallback_queue = queue.Queue(maxsize=64)


def _fallback_worker():
    while True:
        task = _fallback_queue.get()
        try:
            task()
        except Exception as e:  # noqa: BLE001 — worker must survive one bad task
            RNS.log(f"event_bridge: fallback worker task failed: {e}", RNS.LOG_ERROR)
        finally:
            _fallback_queue.task_done()


threading.Thread(
    target=_fallback_worker,
    name="columba-lxmf-fallback",
    daemon=True,
).start()


def _enqueue_fallback(task):
    try:
        _fallback_queue.put_nowait(task)
        return True
    except queue.Full:
        return False


# ----------------------------------------------------------------------------
# Announce dispatch: O(1) hand-off, never work on the announce thread.
#
# RNS's `Transport.receive()` allocates a fresh OS thread for *every* announce
# it hands to a registered announce handler — one `threading.Thread(...)` per
# *matching* handler. LXMF registers two handlers (delivery + propagation) and
# this module registers one per tracked aspect, each scoped by `aspect_filter`
# (see `_AnnounceHandler`), so a mesh announce burst of N destinations
# allocates ~3N threads. What those threads do inline is what keeps them
# alive: the JNI crossings into Kotlin and the Kotlin-side announcement
# translation. On low-end devices a burst is enough to exhaust the process's
# thread slots, and the next `pthread_create` fails with
# `OutOfMemoryError: pthread_create (1040KB max stack) failed: Try again` —
# killing the :reticulum process and every interface with it (columba#1228;
# Sentry COLUMBA-E6/E2/DB/DZ/DP/EF are the same failure).
#
# So `received_announce` stays O(1): it enqueues the raw announce and returns,
# letting the allocating thread die immediately. One module-level worker
# drains the queue FIFO and does the enrichment + Kotlin emit. The queue is
# bounded so a wedged consumer cannot convert thread exhaustion into heap
# exhaustion; shedding announces under that overload matches the announce
# stream's existing best-effort contract (the Kotlin `SharedFlow` behind it
# already drops announcements it cannot buffer via `tryEmit`).
_ANNOUNCE_QUEUE_MAXSIZE = 4096
_ANNOUNCE_DROP_LOG_INTERVAL_S = 10.0

_announce_queue = queue.Queue(maxsize=_ANNOUNCE_QUEUE_MAXSIZE)
_announce_dropped = 0
_announce_drop_logged_at = 0.0
# Bumped by teardown so announce work queued against a stopped stack can never
# be dispatched against the stack that replaces it (see
# `_reset_announce_dispatch`).
_announce_generation = 0


def _announce_worker():
    """Single consumer for queued announces. Daemon thread, never exits."""
    while True:
        item = _announce_queue.get()
        try:
            _dispatch_announce(*item)
        except Exception as e:  # noqa: BLE001 — worker must survive one bad announce
            RNS.log(f"event_bridge: announce dispatch failed: {e}", RNS.LOG_ERROR)
        finally:
            _announce_queue.task_done()


def _reset_announce_dispatch():
    """Fence off and discard announce work queued against a stopped stack.

    Called from `deregister_callbacks()`, i.e. on backend teardown and on
    Apply & Restart. Without it a queued announce could be dispatched seconds
    later — after the replacement stack is live — and be persisted with the
    restart's timestamp, surfacing stale traffic as fresh peer activity.
    """
    global _announce_generation

    # `deregister_callbacks` already holds this RLock; direct resets (tests /
    # harness) still coordinate the bump with the worker's final snapshot.
    with _announce_registration_lock:
        _announce_generation += 1
        while True:
            try:
                _announce_queue.get_nowait()
            except queue.Empty:
                return
            else:
                _announce_queue.task_done()


threading.Thread(
    target=_announce_worker,
    name="columba-announce-dispatch",
    daemon=True,
).start()


def _enqueue_announce(
    generation,
    aspect,
    destination_hash,
    announced_identity,
    app_data,
    announce_packet_hash,
    is_path_response,
):
    """Hand a raw announce to the dispatch worker without blocking.

    Snapshot every mutable input and identity field at this ownership boundary
    before enqueueing. The worker and Kotlin payload never retain a borrowed
    RNS object or source buffer, so mutation after `received_announce` cannot
    change a queued announce. Conversion errors are queued as a rejected item
    so the callback thread never receives an exception and FIFO/worker behavior
    stays unchanged.

    `generation` is the handler's immutable creation-time generation. Tagging
    it here prevents a handler retired mid-snapshot from acquiring the
    replacement stack's generation after it resumes.
    """
    global _announce_dropped, _announce_drop_logged_at

    validation_error = None
    try:
        destination_snapshot = _snapshot_bytes(destination_hash)
        app_data_snapshot = _snapshot_bytes(app_data)
        packet_hash_snapshot = _snapshot_bytes(announce_packet_hash)
        identity_snapshot = _snapshot_announce_identity(announced_identity)
    except Exception as e:  # noqa: BLE001 — preserve worker-side rejection
        destination_snapshot = None
        app_data_snapshot = None
        packet_hash_snapshot = None
        identity_snapshot = ("invalid", None, None, e)
        validation_error = str(e)

    try:
        _announce_queue.put_nowait(
            (
                generation,
                aspect,
                destination_snapshot,
                identity_snapshot,
                app_data_snapshot,
                packet_hash_snapshot,
                bool(is_path_response),
                validation_error,
            )
        )
    except queue.Full:
        _announce_dropped += 1
        import time as _time

        now = _time.time()
        # Rate-limit: a sustained overload must not flood logcat at
        # announce rate on top of the overload itself.
        if now - _announce_drop_logged_at >= _ANNOUNCE_DROP_LOG_INTERVAL_S:
            _announce_drop_logged_at = now
            RNS.log(
                "event_bridge: announce dispatch backlog full "
                f"({_ANNOUNCE_QUEUE_MAXSIZE}), {_announce_dropped} announces dropped",
                RNS.LOG_WARNING,
            )


def _flush_announce_queue(timeout=5.0):
    """Block until every queued announce has been dispatched.

    Nothing in the bridge needs this — the worker drains on its own. It exists
    for tests that assert on emitted payloads, which would otherwise race the
    worker.
    """
    import time as _time

    deadline = _time.time() + timeout
    while _announce_queue.unfinished_tasks and _time.time() < deadline:
        _time.sleep(0.002)
    return not _announce_queue.unfinished_tasks


def _hex(b):
    """bytes / Chaquopy jarray -> lowercase hex str. None passes through."""
    if b is None:
        return None
    if isinstance(b, str):
        return b
    return bytes(b).hex()


def _snapshot_bytes(value):
    """Return an owned immutable bytes snapshot, preserving None.

    bytes are immutable and can be shared safely; mutable byte-like inputs
    (bytearray, memoryview, Chaquopy jarray, list/tuple) are copied now. A
    legacy hex string input is decoded so the private bridge payload always
    carries Python bytes rather than text.
    """
    if value is None:
        return None
    if isinstance(value, bytes):
        return value
    if isinstance(value, str):
        return bytes.fromhex(value)
    return bytes(value)


def _snapshot_announce_identity(announced_identity):
    """Capture identity fields without retaining the live RNS identity."""
    if announced_identity is None:
        return ("absent", None, None, None)
    try:
        identity_hash = _snapshot_bytes(announced_identity.hash)
        public_key = _snapshot_bytes(announced_identity.get_public_key())
    except Exception as e:  # noqa: BLE001 — worker rejects invalid identities
        return ("invalid", None, None, e)
    return ("present", identity_hash, public_key, None)


# The Telemeter codec (pack_telemetry_location, pack_columba_meta,
# unpack_telemetry_location, unpack_columba_meta,
# _assemble_location_telemetry_json, _format_icon_appearance) was
# removed when the codec moved to
# `rns-api/.../util/TelemeterCodec.kt`. Both backends share that one
# implementation now — see the rationale block above this section.
# Inbound `FIELD_TELEMETRY` bytes ride through `_jsonable` (hex-encoded)
# and `PythonEventBridge.assembleLocationTelemetry` calls the shared
# Kotlin codec to decode them; outbound `FIELD_TELEMETRY` arrives
# already-packed from `PythonRnsTelemetry.sendLocationTelemetry`.

def _jsonable(v):
    """Recursively coerce an LXMF field value into a JSON-encodable form.

    bytes / Chaquopy jarray -> hex str; containers recurse; primitives pass
    through; anything else falls back to str().
    """
    if isinstance(v, (bytes, bytearray)):
        return v.hex()
    if v is None or isinstance(v, (str, int, float, bool)):
        return v
    if isinstance(v, dict):
        return {str(k): _jsonable(x) for k, x in v.items()}
    if isinstance(v, (list, tuple)):
        return [_jsonable(x) for x in v]
    try:
        return bytes(v).hex()  # Chaquopy jarray('B') from a Kotlin ByteArray
    except Exception:  # noqa: BLE001
        return str(v)


# --- Discovered-interface snapshot ----------------------------------------
# The Python flavor's discovery surface (PythonRnsTransportAdmin.
# getDiscoveredInterfaces) is called on every Discovered Interfaces screen
# open. RNS persists every interface it has ever heard as its own msgpack
# file under <storage>/discovery/interfaces/ - a long-running node accumulates
# hundreds. The Kotlin side previously pulled the list back as a Python list
# and read ~28 keys off each per-interface dict through Chaquopy: with ~500
# discovered interfaces that is ~15,000 JNI crossings, which dominated the
# screen's load time (a 10s+ spinner).
#
# This function collapses the whole snapshot into a single JSON string on the
# Python side - the same "flatten before crossing JNI" rule as the event
# fan-out - so the Kotlin side makes one callAttr and one string crossing
# regardless of how many interfaces exist. The key remaps (value ->
# stamp_value, sf -> spreading_factor, cr -> coding_rate) are applied here so
# the JSON already matches the shape DiscoveredInterface.parseFromJson
# expects. (The old Kotlin-side reader looked for spreading_factor /
# coding_rate, but upstream RNS stores those as sf / cr - so the LoRa params
# were silently always null before this.) `config_entry` is dropped: it is a
# multi-line config blob no Columba UI reads, and it dominated the payload
# size.

def serialize_discovered_interfaces(handler):
    """Return the live discovered-interface list as a JSON array string.

    `handler` is the `RNS.Discovery.InterfaceDiscovery` instance (transport's
    `discovery_handler` attribute). Returns "[]" when discovery is not active.
    A serialization failure (corrupt/absent files, GIL trouble) also returns
    "[]" rather than raising - an empty list is a valid screen state and is
    far better than an exception that would surface as a load failure.
    """
    if handler is None:
        return "[]"
    try:
        infos = handler.list_discovered_interfaces()
    except Exception as e:
        RNS.log(
            f"event_bridge: list_discovered_interfaces failed: {e}",
            RNS.LOG_ERROR,
        )
        return "[]"
    try:
        payload = []
        for info in infos:
            item = {k: _jsonable(v) for k, v in info.items() if k != "config_entry"}
            # Upstream key -> parser key. Popping the original avoids the
            # JSON carrying the field twice.
            if "value" in item:
                item["stamp_value"] = item.pop("value")
            if "sf" in item:
                item["spreading_factor"] = item.pop("sf")
            if "cr" in item:
                item["coding_rate"] = item.pop("cr")
            payload.append(item)
        return json.dumps(payload)
    except Exception as e:
        RNS.log(
            f"event_bridge: discovered-interface serialization failed: {e}",
            RNS.LOG_ERROR,
        )
        return "[]"


def _emit(callback, payload):
    """Invoke a Kotlin onEvent callback, swallowing exceptions.

    A raised exception here would propagate up an RNS/LXMF internal thread
    and can wedge the stack — the Kotlin side is responsible for its own
    error handling, so a failure to dispatch is logged and dropped.
    """
    if callback is None:
        return
    try:
        callback.onEvent(payload)
    except Exception as e:  # noqa: BLE001 — must not escape onto the RNS thread
        RNS.log(f"event_bridge: onEvent dispatch failed: {e}", RNS.LOG_ERROR)


# Aspects Columba tracks. RNS 1.6.0 keys announce handlers by the name hash of
# the handler's `aspect_filter` and only invokes a handler for announces whose
# embedded name hash matches, so we register one handler per aspect (see
# `_AnnounceHandler`). Announces for unrelated aspects never reach this module
# at all — no thread hand-off, no queue slot, no JNI crossing, no Room write —
# and the aspect of a delivered announce is known from the handler that
# received it, so no per-announce hash recomputation is needed.
_KNOWN_ASPECTS = ("lxmf.delivery", "lxmf.propagation", "nomadnetwork.node", "lxst.telephony")


def _format_iface_for_emit(iface):
    """Resolve an RNS Interface object to a structured display string.

    Goal: every emitted `receiving_interface` carries a class signal the
    kotlin `InterfaceType.fromName` classifier can pattern-match (otherwise
    rows store as `UNKNOWN` and the announce-card icon disappears — the
    recurring regression this helper exists to prevent).

    Strategy:
      1. If `__str__` already returns a structured `"AnyClass[content]"`
         shape — true for AutoInterface, AutoInterfacePeer, TCPInterface,
         BackboneInterface, LocalServerInterface, RNodeInterface and most
         other upstream subclasses — use it verbatim. This preserves
         per-peer detail like `AutoInterfacePeer[wlan0/fe80::…]` (the
         `ifname/addr` joined form, NOT just `.name` which is unset on
         that subclass) so the kotlin `extractFriendlyName` parser still
         derives the right display label.
      2. Otherwise, `__str__` returned a bare name (a subclass that
         doesn't override, or one that returns just `.name`). Wrap it
         with the actual `type(iface).__name__` so the classifier still
         has a class token to match — e.g. `"homelab"` becomes
         `"TCPClientInterface[homelab]"`.
    """
    raw_str = str(iface) if iface is not None else ""
    if "[" in raw_str and raw_str.endswith("]"):
        return raw_str
    cls_name = type(iface).__name__ if iface is not None else ""
    return f"{cls_name}[{raw_str}]"


class _AnnounceHandler:
    """RNS announce handler scoped to a single aspect.

    RNS 1.6.0 keys announce handlers by `Destination.name_hash(aspect_filter)`
    and only invokes a handler for announces whose embedded name hash matches,
    so one handler per tracked aspect replaces the old `aspect_filter = None`
    catch-all that forced every announce on the network through the dispatch
    queue only for the aspect filter to drop it afterwards. The handler knows
    its own aspect, so it travels with the announce instead of being
    re-derived by hashing.

    RNS allocates one OS thread per announce per *matching* handler to invoke
    this method (`Transport.receive()`), so it MUST return immediately: the
    raw announce is handed to the module-level dispatch worker (see the
    announce-dispatch comment above), which flattens the announce and hands it
    off to Kotlin.
    """

    receive_path_responses = True

    def __init__(self, aspect):
        self.aspect_filter = aspect
        # Immutable generation captured at creation. Ordinary running-stack
        # re-registration reuses the handler object, preserving this value;
        # teardown creates fresh handlers after `_reset_announce_dispatch`
        # bumps the module generation.
        self._generation = _announce_generation
        # Cleared when the handler is retired by teardown/reconciliation. RNS
        # dispatch may already hold a snapshot of the old batch, so this early
        # check avoids starting snapshot work at all; the captured generation
        # still fences an invocation already past this check.
        self._active = True

    def received_announce(
        self,
        destination_hash,
        announced_identity,
        app_data,
        announce_packet_hash=None,
        is_path_response=False,
    ):
        if not self._active:
            return
        _enqueue_announce(
            self._generation,
            self.aspect_filter,
            destination_hash,
            announced_identity,
            app_data,
            announce_packet_hash,
            is_path_response,
        )


def _current_announce_callback(generation):
    """Atomically validate the item generation and capture the announce sink.

    Teardown bumps `_announce_generation` under `_announce_registration_lock`;
    register_callbacks installs `_on_announce` under the same lock. Validating
    and selecting in one lock acquisition keeps an in-flight worker from
    reading the replacement callback after teardown. Callback execution stays
    outside the lock so Kotlin work never blocks registration or teardown.
    """
    with _announce_registration_lock:
        if generation != _announce_generation:
            return None
        return _on_announce


def _dispatch_announce(
    generation,
    aspect,
    destination_hash,
    identity_snapshot,
    app_data,
    announce_packet_hash,
    is_path_response,
    validation_error=None,
):
    """Enrich one announce and emit it to Kotlin. Runs on the dispatch worker.

    `generation` is the one captured when the announce was enqueued; a mismatch
    means the stack that received it is gone, so it is dropped rather than
    delivered to whichever Kotlin sink is registered now. `aspect` is the
    `aspect_filter` of the handler that received the announce — RNS 1.6.0 only
    delivers an announce to handlers whose aspect name hash matches, so the
    aspect needs no resolution and untracked aspects never reach this worker.

    All byte inputs are snapshots captured by `_enqueue_announce`; the payload
    carries private Python bytes fields directly to Kotlin with no `_hex`
    intermediate. Validation/rejection behavior matches the legacy worker:
    absent/invalid identities and malformed field snapshots are dropped.

    The early generation check only avoids enrichment work on already-stale
    items; validation is repeated atomically with callback selection before
    emitting (see `_current_announce_callback`), because hops/interface
    lookups can outlive a teardown that bumps the generation.
    """
    # Early reject avoids enrichment for already-stale items; the authoritative
    # generation check happens with callback selection before emit below.
    if generation != _announce_generation:
        return
    if validation_error is not None:
        RNS.log(f"event_bridge: announce dispatch failed: {validation_error}", RNS.LOG_ERROR)
        return
    identity_kind, identity_hash, public_key, identity_error = identity_snapshot
    if identity_kind == "absent":
        return
    if identity_kind == "invalid":
        RNS.log(f"event_bridge: announce dispatch failed: {identity_error}", RNS.LOG_ERROR)
        return

    hops = 0
    try:
        heard_hops = RNS.Transport.hops_to(destination_hash)
        # PATHFINDER_M is RNS's "hop count unknown" sentinel — surface 0 instead.
        hops = 0 if heard_hops == RNS.Transport.PATHFINDER_M else heard_hops
    except Exception as e:  # noqa: BLE001 — enrichment is best-effort, never fatal
        RNS.log(f"event_bridge: announce hops lookup failed: {e}", RNS.LOG_DEBUG)

    # Receiving interface annotation. RNS doesn't surface a per-announce
    # `received_on` interface on `received_announce(...)` — we have to
    # look it up from `Transport.path_table[destination_hash][5]` (the
    # IDX_PT_RVCD_IF slot). Same fallback the LXMF delivery handler
    # uses below. Without this every announce shipped to Kotlin had
    # `receiving_interface = ""`, so 99% of `announces` rows landed
    # with `receivingInterfaceType = "UNKNOWN"` and the announce-stream
    # interface-type icon never rendered.
    recv_iface_name = None
    try:
        path_entry = RNS.Transport.path_table.get(destination_hash)
        if path_entry is not None and len(path_entry) > 5:
            iface = path_entry[5]
            if iface is not None:
                recv_iface_name = _format_iface_for_emit(iface)
    except Exception as e:  # noqa: BLE001 — annotation is best-effort, never fatal
        RNS.log(
            f"event_bridge: receiving_interface lookup failed: {e}",
            RNS.LOG_DEBUG,
        )

    payload = {
        "destination_hash": destination_hash,
        "identity_hash": identity_hash,
        "public_key": public_key,
        "app_data": app_data,
        "announce_packet_hash": announce_packet_hash,
        "is_path_response": bool(is_path_response),
        "receiving_interface": recv_iface_name,
        "aspect": aspect,
        "hops": hops,
    }
    callback = _current_announce_callback(generation)
    if callback is None:
        return
    _emit(callback, payload)


# Inbound LXMF message-size cap (KB; 0 = unlimited). Set from Kotlin via
# set_incoming_message_size_limit(); enforced in two places:
#   1. Pre-transfer, on link-based (DIRECT) delivery: LXMF's own gate
#      `LXMRouter.delivery_per_transfer_limit` (see _apply_incoming_limit_to_router()).
#      Without it, LXMF's built-in default (LXMRouter.DELIVERY_LIMIT = 1000,
#      i.e. 1,000,000 bytes) rejects every inbound direct-delivery resource
#      above ~1 MB at resource-advertisement time (before a single byte is
#      transferred) no matter what the user configured (columba#1106).
#   2. Post-reassembly, for all delivery methods (incl. opportunistic, which
#      has no pre-transfer hook): the drop in _lxmf_delivery_callback().
#
# `_incoming_message_size_limit_configured` tracks whether the host has pushed
# a cap in this process. Until it has, the pre-transfer gate keeps LXMF's
# built-in conservative default (1000 decimal KB) instead of the "unlimited"
# sentinel: the host pushes the persisted cap asynchronously after backend
# init, and in that window an oversized direct delivery must be refused at
# advertisement time, not transferred and dropped after reassembly.
_incoming_message_size_limit_kb = 0
_incoming_message_size_limit_configured = False

# Sentinel for "unlimited" on LXMF's delivery_per_transfer_limit (decimal KB,
# ~= 1 TB). Upstream LXMF's delivery_resource_advertised() multiplies the
# limit by 1000 *before* its `limit != None` check, so assigning None at
# runtime crashes the callback with TypeError — a large finite value is the
# only safe way to express "no cap" against the pinned LXMF.
_UNLIMITED_DELIVERY_LIMIT_KB = 1024 * 1024 * 1024


def _delivery_limit_decimal_kb(limit_kb):
    """Convert the app's binary-KB cap to LXMF's decimal-KB gate value.

    0 (unlimited) maps to the large finite sentinel (see
    _UNLIMITED_DELIVERY_LIMIT_KB); positive values are converted with a
    ceiling so the pre-transfer gate never rejects a message the cap
    allows.
    """
    if limit_kb <= 0:
        return _UNLIMITED_DELIVERY_LIMIT_KB
    return -(-(limit_kb * 1024) // 1000)


def prime_incoming_message_size_limit(router, limit_kb):
    """Store the cap and apply it to a freshly constructed router.

    Called by the backend runtime right after LXMRouter construction -
    before register_callbacks() has wired the module-level router and
    before the delivery destination can receive traffic - so the first
    DIRECT resource advertisement is already evaluated against the
    user's configured gate instead of LXMF's built-in 1000 KB default
    (columba#1106 startup window). 0 = unlimited (sentinel).
    """
    global _incoming_message_size_limit_kb, _incoming_message_size_limit_configured
    _incoming_message_size_limit_kb = max(0, int(limit_kb))
    _incoming_message_size_limit_configured = True
    if router is not None:
        try:
            router.delivery_per_transfer_limit = _delivery_limit_decimal_kb(
                _incoming_message_size_limit_kb,
            )
            RNS.log(
                "event_bridge: LXMF delivery_per_transfer_limit primed to "
                f"{router.delivery_per_transfer_limit} KB (decimal)",
                RNS.LOG_DEBUG,
            )
        except Exception as e:  # noqa: BLE001 - never fatal; host push re-applies later
            RNS.log(
                f"event_bridge: failed to prime incoming limit: {e}",
                RNS.LOG_WARNING,
            )
    RNS.log(
        "event_bridge: incoming message size limit primed to "
        f"{_incoming_message_size_limit_kb or 'unlimited'} KB",
        RNS.LOG_DEBUG,
    )


def _apply_incoming_limit_to_router():
    """Mirror _incoming_message_size_limit_kb onto LXMF's pre-transfer gate.

    `LXMRouter.delivery_per_transfer_limit` is checked in
    `delivery_resource_advertised()` when a peer starts a link-based (DIRECT)
    resource transfer: if the advertised size exceeds
    `delivery_per_transfer_limit * 1000` bytes, the transfer is refused before
    any data moves. LXMF's constructor default is DELIVERY_LIMIT (1000 KB
    decimal), and nothing in Columba's Python stack updated it, so the user's
    "incoming message size" setting was silently ignored for direct delivery
    (columba#1106).

    Unit note: Columba's setting is binary KB (the post-reassembly drop
    compares against `limit_kb * 1024`), while LXMF compares against
    `limit_kb * 1000` - convert with a ceiling so the pre-transfer gate
    never rejects a message the user's cap would allow; the post-reassembly
    drop remains the strict gate.

    While the host has not pushed a cap yet (fresh process, pre-init window),
    this is a no-op on purpose: the router keeps LXMF's built-in conservative
    1000 decimal KB default instead of being widened to the "unlimited"
    sentinel (see _incoming_message_size_limit_configured).
    """
    if _lxmf_router is None:
        return
    if not _incoming_message_size_limit_configured:
        return
    try:
        _lxmf_router.delivery_per_transfer_limit = _delivery_limit_decimal_kb(
            _incoming_message_size_limit_kb,
        )
        RNS.log(
            "event_bridge: LXMF delivery_per_transfer_limit set to "
            f"{_lxmf_router.delivery_per_transfer_limit} KB (decimal)",
            RNS.LOG_DEBUG,
        )
    except Exception as e:  # noqa: BLE001 — never fatal; post-reassembly drop still applies
        RNS.log(f"event_bridge: failed to apply incoming limit to LXMF router: {e}", RNS.LOG_WARNING)


def set_incoming_message_size_limit(limit_kb):
    """Set the inbound LXMF message-size cap (KB; 0 = unlimited).

    The lxmf-kt port (kotlin backend) has a real `incomingMessageSizeLimitKb`;
    this is the Python-backend equivalent, enforced both pre-transfer
    (delivery_per_transfer_limit, link-based delivery) and post-reassembly
    (all methods - see _lxmf_delivery_callback()).
    """
    global _incoming_message_size_limit_kb, _incoming_message_size_limit_configured
    _incoming_message_size_limit_kb = max(0, int(limit_kb))
    _incoming_message_size_limit_configured = True
    _apply_incoming_limit_to_router()
    RNS.log(
        "event_bridge: incoming message size limit set to "
        f"{_incoming_message_size_limit_kb or 'unlimited'} KB",
        RNS.LOG_DEBUG,
    )


def _signal_metrics(interface_obj):
    """Extract (rssi, snr) from a receiving `RNS.Interface` at delivery time.

    Ports release/v0.10.x's `signal_quality.extract_signal_metrics` — RNode-class
    interfaces (`RNodeInterface`, `RNodeMultiInterface`) expose `get_rssi()` +
    `get_snr()`; TCP / Auto / Backbone interfaces don't, so the result is
    `(None, None)` for those (same null-when-unavailable shape the kotlin
    backend produces for non-RNode paths).

    BLE per-peer RSSI lookup (v0.10.x's `BLEPeerInterface` -> `parent.driver.
    get_peer_rssi(peer_address)` special case) is intentionally NOT ported here:
    BLE-on-Python interface deployment is a separate task — once a Columba
    BLE driver lands Python-side, this helper grows the `BLEPeerInterface`
    branch then.

    Best-effort: any attribute-access / call exception falls back to `None`,
    because a signal-metrics failure must not wedge inbound message delivery.
    """
    rssi = None
    snr = None
    if interface_obj is None:
        return rssi, snr
    try:
        if hasattr(interface_obj, "get_rssi"):
            v = interface_obj.get_rssi()
            if v is not None:
                rssi = int(v)
    except Exception as e:  # noqa: BLE001
        RNS.log(f"event_bridge: get_rssi failed: {e}", RNS.LOG_DEBUG)
    try:
        if hasattr(interface_obj, "get_snr"):
            v = interface_obj.get_snr()
            if v is not None:
                snr = float(v)
    except Exception as e:  # noqa: BLE001
        RNS.log(f"event_bridge: get_snr failed: {e}", RNS.LOG_DEBUG)
    return rssi, snr


# ----------------------------------------------------------------------------
# Telemetry collector / host-mode state. When `_collector_enabled` is True the
# inbound delivery callback below mirrors any FIELD_TELEMETRY message into
# `_collected_telemetry`, and responds to FIELD_COMMANDS requests from
# allow-listed identities with FIELD_TELEMETRY_STREAM. State held module-level
# so an "Apply & Restart" lifecycle re-applies via Kotlin's
# `PythonRnsTelemetry` re-calling the setters at init.
#
# Mirrors `release/v0.10.x`'s
# `reticulum_wrapper.set_telemetry_collector_enabled / store_own_telemetry /
# set_telemetry_allowed_requesters` exactly. The dual-build hosts the same
# responder logic in this Python module rather than in a Kotlin Chaquopy
# bridge because the LXMF response (`router.handle_outbound`) needs the
# live `RNS.Destination` / `RNS.Identity.recall` Python objects — staying
# on the Python side avoids a JNI round-trip per request.
# ----------------------------------------------------------------------------
_collector_enabled = False
# {hex_source_hash: {"timestamp": int, "packed_telemetry": bytes,
#                    "appearance": list_or_None, "received_at": float}}
_collected_telemetry = {}
# Set of lowercase 32-char hex identity hashes allowed to request the
# stream. Empty set means "block all requests" (matches Sideband + the UI
# warning in LocationSharingCard's AllowedRequestersSection).
_collector_allowed_requesters = set()


def _local_lxmf_destination(router=None):
    """Return the host's local LXMF delivery `RNS.Destination`, or None.

    `LXMRouter` exposes registered delivery destinations as a
    `delivery_destinations` dict (keyed by destination hash, value is the
    `RNS.Destination` instance). Columba registers exactly one identity
    per process via `LXMRouter.register_delivery_identity` — we want that
    sole destination as both the `source` for outbound LXMessages and the
    key (its `hexhash`) for storing the host's own telemetry. Returns the
    first registered destination, or None when the router hasn't built
    one yet (early-init race).

    Pass [router] to look up the destination on a specific router (the one
    an announce is about to use). When omitted, the bridge's module-level
    `_lxmf_router` is used, which is the right default for event callbacks
    but can lag the live router across the start->wire and restart windows.
    """
    target = router if router is not None else _lxmf_router
    if target is None:
        return None
    try:
        dests = getattr(target, "delivery_destinations", None)
        if not dests:
            return None
        # `delivery_destinations` is a dict — values() handles both
        # legacy list shape (defensive) and the documented dict shape.
        for d in dests.values() if isinstance(dests, dict) else dests:
            return d
        return None
    except Exception as e:  # noqa: BLE001 — defensive; never wedge on a missing attr
        RNS.log(f"event_bridge: _local_lxmf_destination failed: {e}", RNS.LOG_DEBUG)
        return None


def set_display_name(display_name, router=None):
    """Update the local delivery destination's display name.

    Called by `PythonRnsCore.triggerAutoAnnounce` immediately before it
    re-announces. LXMF's `LXMRouter.get_announce_app_data` reads
    `display_name` off the delivery destination live when it builds the
    announce app_data, so updating this attribute is enough for the *next*
    announce to carry the fresh name - no re-registration required.

    The destination is looked up on [router] when supplied (the router the
    announce is about to use), so the name always lands on the exact
    destination that will broadcast it - never on a stale router's copy that
    can linger across the start->wire window or an in-process restart. When
    [router] is None the module-level `_lxmf_router` is used.

    Returns True when the name was applied, False when there is no router or
    no registered delivery destination yet (early-init race / registration
    failure). Fail closed: never throw into the announce path.
    """
    destination = _local_lxmf_destination(router)
    if destination is None:
        RNS.log("event_bridge: set_display_name - no delivery destination yet",
                RNS.LOG_DEBUG)
        return False
    try:
        destination.display_name = display_name
        return True
    except Exception as e:  # noqa: BLE001 - defensive; never wedge the announce path
        RNS.log(f"event_bridge: set_display_name failed: {e}", RNS.LOG_DEBUG)
        return False


def set_collector_enabled(enabled):
    """Toggle telemetry-host mode. Called by `PythonRnsTelemetry.setTelemetryCollectorMode`.

    On disable, drop any collected telemetry so a stale set doesn't get
    served the next time the host re-enables. Idempotent.
    """
    global _collector_enabled
    _collector_enabled = bool(enabled)
    if not _collector_enabled:
        _collected_telemetry.clear()
    RNS.log(
        f"event_bridge: telemetry collector mode -> {_collector_enabled}",
        RNS.LOG_DEBUG,
    )


def set_collector_allowed_requesters(hashes_iter):
    """Replace the allow-list of requester identity hashes. Lowercased here
    so the inbound-command check can match without re-normalising.

    Empty set is allowed and means "block all" — matches Sideband.
    """
    global _collector_allowed_requesters
    _collector_allowed_requesters = {str(h).lower() for h in hashes_iter if h}
    RNS.log(
        f"event_bridge: telemetry allowed-requesters -> "
        f"{len(_collector_allowed_requesters)} entries",
        RNS.LOG_DEBUG,
    )


def store_own_telemetry(packed_bytes, timestamp_seconds, appearance):
    """Fold the host's own latest telemetry into the collected set so it
    rides out in FIELD_TELEMETRY_STREAM responses to group members.

    Called by `PythonRnsTelemetry.storeOwnTelemetry` whenever the host
    runs its periodic / Send-Now path with `collectorAddress == self`.
    Keyed by the host's local LXMF destination hash.

    `appearance` is the FIELD_ICON_APPEARANCE list `[icon_name, fg_bytes,
    bg_bytes]` or None.
    """
    if not _collector_enabled:
        # Host mode flipped off between the Kotlin send and this call —
        # silently ignore. The Kotlin side already gates this earlier
        # but the race exists at process startup.
        return
    delivery_dest = _local_lxmf_destination()
    if delivery_dest is None:
        RNS.log(
            "event_bridge: store_own_telemetry skipped — no local LXMF delivery destination",
            RNS.LOG_DEBUG,
        )
        return
    own_hash_hex = delivery_dest.hexhash
    packed = bytes(packed_bytes) if not isinstance(packed_bytes, (bytes, bytearray)) else bytes(packed_bytes)
    appearance_list = None
    if appearance is not None:
        try:
            # Chaquopy may hand over a List<Object>; normalise to a real Python list
            # so the eventual msgpack encode doesn't choke on jvm types.
            appearance_list = list(appearance)
            # bytes fields inside the appearance list (fg + bg color bytes) likewise.
            appearance_list = [
                bytes(v) if isinstance(v, (bytes, bytearray)) or hasattr(v, "__iter__") and not isinstance(v, str) else v
                for v in appearance_list
            ]
        except Exception as e:  # noqa: BLE001 — appearance is optional
            RNS.log(f"event_bridge: appearance normalisation failed: {e}", RNS.LOG_DEBUG)
            appearance_list = None
    _store_telemetry_for_collector(own_hash_hex, packed, int(timestamp_seconds), appearance_list)


def _store_telemetry_for_collector(source_hash_hex, packed_telemetry, timestamp, appearance):
    """Internal: insert/update one entry in the collected set.

    Called from `store_own_telemetry` for the host's own location AND
    from `_lxmf_delivery_callback` for inbound member telemetry while
    host mode is on.
    """
    import time as _time
    _collected_telemetry[source_hash_hex] = {
        "timestamp": int(timestamp),
        "packed_telemetry": packed_telemetry,
        "appearance": appearance,
        "received_at": _time.time(),
    }


def _cleanup_expired_collected_telemetry():
    """Evict collector entries older than `_COLLECTOR_RETENTION_SECONDS`.
    Called immediately before building a stream response so the bytes on
    the wire stay bounded.
    """
    import time as _time
    now = _time.time()
    expired = [k for k, v in _collected_telemetry.items()
               if now - v.get("received_at", 0) > _COLLECTOR_RETENTION_SECONDS]
    for k in expired:
        _collected_telemetry.pop(k, None)


def _send_telemetry_stream_response(requester_hash_bytes, requester_identity, timebase):
    """Build + handoff a FIELD_TELEMETRY_STREAM LXMessage to the requester.

    `requester_hash_bytes` is the source_hash of the inbound request
    (the requester's LXMF delivery hash). `requester_identity` is the
    `RNS.Identity` instance, looked up via `RNS.Identity.recall`.
    `timebase` is the request's timebase int — entries with
    `received_at >= timebase` are included (0 / None means "all").

    Mirrors `release/v0.10.x`'s shape so a Columba <-> Columba host /
    member pair on either branch interops over the same wire format.
    """
    delivery_dest = _local_lxmf_destination()
    if delivery_dest is None:
        RNS.log(
            "event_bridge: stream response skipped — no local LXMF delivery destination",
            RNS.LOG_WARNING,
        )
        return
    try:
        _cleanup_expired_collected_telemetry()
        entries = []
        for source_hash_hex, entry in _collected_telemetry.items():
            received_at = entry.get("received_at", 0)
            if timebase and received_at < timebase:
                continue
            entries.append([
                bytes.fromhex(source_hash_hex),
                int(entry.get("timestamp", 0)),
                entry.get("packed_telemetry", b""),
                entry.get("appearance"),
            ])

        RNS.log(
            f"event_bridge: telemetry stream response to "
            f"{requester_hash_bytes.hex()[:16]} — {len(entries)} entries (timebase={timebase})",
            RNS.LOG_DEBUG,
        )

        if _destination_resolver is None:
            RNS.log(
                "event_bridge: telemetry stream response skipped — destination resolver unavailable",
                RNS.LOG_WARNING,
            )
            return
        destination = _destination_resolver.resolve(requester_identity)
        fields = {LXMF.FIELD_TELEMETRY_STREAM: entries}
        lxmessage = LXMF.LXMessage(
            destination,
            delivery_dest,
            "",
            fields=fields,
            desired_method=LXMF.LXMessage.DIRECT,
        )
        _lxmf_router.handle_outbound(lxmessage)
    except Exception as e:  # noqa: BLE001 — never wedge the delivery thread
        RNS.log(f"event_bridge: telemetry stream response failed: {e}", RNS.LOG_ERROR)


def _maybe_handle_telemetry_request(message):
    """Inspect an inbound LXMessage for a Sideband telemetry request command.

    Returns True if the message was consumed by the collector responder
    (no further processing needed — the delivery callback should skip
    chat emission). Returns False otherwise.
    """
    if not _collector_enabled:
        return False
    fields = getattr(message, "fields", None)
    if not fields or LXMF.FIELD_COMMANDS not in fields:
        return False
    commands = fields[LXMF.FIELD_COMMANDS]
    if not isinstance(commands, list):
        return False
    handled = False
    for command_dict in commands:
        if not isinstance(command_dict, dict):
            continue
        if _COMMAND_TELEMETRY_REQUEST not in command_dict:
            continue
        args = command_dict[_COMMAND_TELEMETRY_REQUEST]
        timebase = args[0] if isinstance(args, (list, tuple)) and len(args) > 0 else 0
        # Sideband sometimes packs args[1] = is_collector_request; we
        # respond to any telemetry request from an allow-listed requester.
        requester_hash = _hex(getattr(message, "source_hash", None))
        if not requester_hash:
            continue
        if requester_hash not in _collector_allowed_requesters:
            RNS.log(
                f"event_bridge: telemetry request BLOCKED from "
                f"{requester_hash[:16]} (not in allow-list; have "
                f"{len(_collector_allowed_requesters)} entries)",
                RNS.LOG_DEBUG,
            )
            handled = True
            continue
        requester_identity = RNS.Identity.recall(message.source_hash) or \
            RNS.Identity.recall(message.source_hash, from_identity_hash=True)
        if requester_identity is None:
            RNS.log(
                f"event_bridge: telemetry request from {requester_hash[:16]} "
                "had no recallable identity — dropping",
                RNS.LOG_WARNING,
            )
            handled = True
            continue
        _send_telemetry_stream_response(message.source_hash, requester_identity, timebase)
        handled = True
    return handled


def _maybe_collect_inbound_telemetry(message):
    """Mirror an inbound member's FIELD_TELEMETRY into `_collected_telemetry`
    while host mode is on, so subsequent FIELD_COMMANDS requests see it.
    """
    if not _collector_enabled:
        return
    fields = getattr(message, "fields", None)
    if not fields or LXMF.FIELD_TELEMETRY not in fields:
        return
    source_hash = getattr(message, "source_hash", None)
    if source_hash is None:
        return
    source_hash_hex = _hex(source_hash)
    packed = fields[LXMF.FIELD_TELEMETRY]
    if not isinstance(packed, (bytes, bytearray)):
        return
    timestamp = getattr(message, "timestamp", None) or 0
    appearance = fields.get(LXMF.FIELD_ICON_APPEARANCE)
    _store_telemetry_for_collector(source_hash_hex, bytes(packed), int(timestamp), appearance)


def _lxmf_delivery_callback(message):
    """LXMRouter delivery callback. `message` is an upstream LXMessage."""
    try:
        # Telemetry collector / host-mode hooks. Run BEFORE the usual
        # message-emit path so a telemetry-stream request is consumed
        # silently (no chat row) and so an inbound FIELD_TELEMETRY from a
        # group member is folded into our collected set in time to be
        # served by the next FIELD_COMMANDS response.
        _maybe_collect_inbound_telemetry(message)
        if _maybe_handle_telemetry_request(message):
            # Pure command-frame request — Sideband never carries chat
            # content alongside one. Skip the rest of the delivery handler
            # so this never appears as a user-visible message.
            return

        # Post-reassembly inbound size cap — see set_incoming_message_size_limit().
        if _incoming_message_size_limit_kb > 0:
            packed = getattr(message, "packed", None)
            size = len(packed) if packed else len(getattr(message, "content", b"") or b"")
            if size > _incoming_message_size_limit_kb * 1024:
                RNS.log(
                    f"event_bridge: dropping inbound LXMF message ({size} B > "
                    f"{_incoming_message_size_limit_kb} KB limit)",
                    RNS.LOG_WARNING,
                )
                return

        # Field keys are ints (LXMF FIELD_* constants). JSON-encode the whole
        # field map Python-side — bytes become hex strings — so the Kotlin
        # side gets one `fields_json` string instead of a JNI hop per value.
        #
        # FIELD_TELEMETRY (0x02) used to get pre-assembled into a
        # Columba JSON shape here; that work moved to
        # `rns-api/.../util/TelemeterCodec.kt` and
        # `PythonEventBridge.assembleLocationTelemetry` decodes the
        # raw msgpack bytes Kotlin-side. The Python tree now passes
        # FIELD_TELEMETRY through `_jsonable` like any other binary
        # field — hex-encoded for the JNI hop, no Telemeter awareness.
        fields_json = None
        if getattr(message, "fields", None):
            fields_json = json.dumps(
                {str(k): _jsonable(v) for k, v in message.fields.items()}
            )
        # Receiving-interface annotation + signal metrics. Two sources, in
        # priority order (mirrors release/v0.10.x's _on_lxmf_delivery):
        #   1. torlando-tech LXMF fork (based on upstream 1.3.0)
        #      sets `message.receiving_interface` (RNS.Interface) +
        #      `message.receiving_hops` on inbound opportunistic messages.
        #      Upstream LXMF leaves these off entirely, so getattr-guard.
        #   2. Fallback to `RNS.Transport.path_table[source_hash][5]` for
        #      link-based deliveries (DIRECT method) and for any case where
        #      the LXMF annotation didn't fire — every reachable destination
        #      has a path_table entry whose index 5 is the receiving interface
        #      object. Hops independently fall back to `RNS.Transport.hops_to`.
        recv_iface = getattr(message, "receiving_interface", None)
        recv_hops = getattr(message, "receiving_hops", None)
        source_hash_bytes = getattr(message, "source_hash", None)
        source_hash_snapshot = _snapshot_bytes(source_hash_bytes)
        destination_hash_snapshot = _snapshot_bytes(getattr(message, "destination_hash", None))
        if (recv_iface is None or recv_hops is None) and source_hash_bytes is not None:
            try:
                if recv_iface is None:
                    path_entry = RNS.Transport.path_table.get(source_hash_bytes)
                    if path_entry is not None and len(path_entry) > 5:
                        recv_iface = path_entry[5]
                if recv_hops is None:
                    h = RNS.Transport.hops_to(source_hash_bytes)
                    if h != RNS.Transport.PATHFINDER_M:
                        recv_hops = h
            except Exception as e:  # noqa: BLE001 — fallback is best-effort
                RNS.log(
                    f"event_bridge: path_table fallback failed: {e}",
                    RNS.LOG_DEBUG,
                )

        # Resolve the interface object to a structured
        # `"ClassName[content]"` string — same format the announce-receive
        # path emits, so the kotlin classifier's pattern match is
        # deterministic regardless of what user-given `.name` an interface
        # carries. See `_format_iface_for_emit` for the rationale.
        recv_iface_name = None
        if recv_iface is not None:
            recv_iface_name = _format_iface_for_emit(recv_iface)

        rssi = getattr(message, "rssi", None)
        snr = getattr(message, "snr", None)

        payload = {
            # Message hash remains a persistent/identifier key in textual hex;
            # only the private byte-only callback fields cross as Python bytes.
            "hash": _hex(getattr(message, "hash", None)),
            "source_hash": source_hash_snapshot,
            "destination_hash": destination_hash_snapshot,
            "title": message.title.decode("utf-8", "replace") if getattr(message, "title", None) else "",
            "content": message.content.decode("utf-8", "replace") if getattr(message, "content", None) else "",
            "timestamp": getattr(message, "timestamp", None),
            "signature_validated": bool(getattr(message, "signature_validated", False)),
            "unverified_reason": getattr(message, "unverified_reason", None),
            "signature_evidence": (
                _snapshot_bytes(getattr(message, "packed", None))
                if not getattr(message, "signature_validated", False)
                and getattr(message, "unverified_reason", None) == LXMF.LXMessage.SOURCE_UNKNOWN
                else None
            ),
            "stamp_valid": bool(getattr(message, "stamp_valid", False)),
            "method": getattr(message, "method", None),
            "fields_json": fields_json,
            "receiving_interface": recv_iface_name,
            "receiving_hops": recv_hops,
            "rssi": rssi,
            "snr": snr,
        }
        _emit(_on_lxmf_delivery, payload)
    except Exception as e:  # noqa: BLE001
        RNS.log(f"event_bridge: lxmf delivery translation failed: {e}", RNS.LOG_ERROR)


# ----------------------------------------------------------------------------
# Bounded execution of RNS deferred announce-handler callbacks.
#
# The O(1) hand-off above keeps each RNS callback thread short-lived, but RNS
# 1.6.1 still *creates* one OS thread per announce per matching handler:
# `Transport.inbound()` appends a `threading.Thread(target=job)` to
# `Transport.pending_callbacks`, and `Transport.jobloop()` then `.start()`s
# every queued thread at once. An announce burst therefore still spikes the
# process thread count. On low-end devices that's enough to make an unrelated
# `pthread_create` fail (Sentry COLUMBA-DP: a Dispatchers.Default worker spawn
# in BleAdvertiser.startRefreshJob; also COLUMBA-DB/EM/EF).
#
# `pending_callbacks` is only fed by announce-handler dispatch, so we replace
# it with a list whose `append()` hands the callback's target to a fixed pool
# of worker threads. No RNS source is modified; RNS still drains the list
# with `while Transport.pending_callbacks: ...pop(0).start()`, which simply
# finds it empty. The pool has several workers so one slow handler (e.g.
# LXMF propagation auto-peering) cannot stall delivery announces, and a bounded
# queue so a wedged handler cannot turn thread exhaustion into heap exhaustion.
_CALLBACK_WORKERS = 4
_CALLBACK_QUEUE_MAXSIZE = 4096
_CALLBACK_DROP_LOG_INTERVAL_S = 10.0

_callback_queue = queue.Queue(maxsize=_CALLBACK_QUEUE_MAXSIZE)
_callback_workers_started = False
_callback_workers_lock = threading.Lock()
_callback_dropped = 0
_callback_drop_logged_at = 0.0


def _callback_worker():
    """Runs deferred RNS announce-handler callbacks. Daemon, never exits."""
    while True:
        target, args, kwargs = _callback_queue.get()
        try:
            target(*args, **kwargs)
        except Exception as e:  # noqa: BLE001 — worker must survive one bad callback
            RNS.log(f"event_bridge: deferred RNS callback failed: {e}", RNS.LOG_ERROR)
            try:
                RNS.trace_exception(e)
            except Exception:  # noqa: BLE001
                pass
        finally:
            _callback_queue.task_done()


def _ensure_callback_workers():
    global _callback_workers_started
    with _callback_workers_lock:
        if _callback_workers_started:
            return
        for i in range(_CALLBACK_WORKERS):
            threading.Thread(
                target=_callback_worker,
                name=f"columba-rns-callback-{i}",
                daemon=True,
            ).start()
        _callback_workers_started = True


def _submit_deferred_callback(target, args=(), kwargs=None):
    """Queue a callback for the worker pool. Returns False if it was shed."""
    global _callback_dropped, _callback_drop_logged_at
    _ensure_callback_workers()
    try:
        _callback_queue.put_nowait((target, tuple(args or ()), dict(kwargs or {})))
        return True
    except queue.Full:
        _callback_dropped += 1
        import time as _time

        now = _time.monotonic()
        if now - _callback_drop_logged_at >= _CALLBACK_DROP_LOG_INTERVAL_S:
            _callback_drop_logged_at = now
            RNS.log(
                "event_bridge: deferred RNS callback queue full "
                f"(size={_CALLBACK_QUEUE_MAXSIZE}), dropped {_callback_dropped} "
                "announce callback(s) so far",
                RNS.LOG_WARNING,
            )
        return False


class _PooledCallbackList(list):
    """Drop-in for `RNS.Transport.pending_callbacks` that never holds threads.

    Unstarted `threading.Thread` objects are unwrapped and their target runs
    on the bounded worker pool; any other callable is submitted as-is. The
    list itself stays empty, so RNS's jobloop launches nothing.
    """

    def append(self, item):
        if isinstance(item, threading.Thread) and not item.is_alive():
            target = getattr(item, "_target", None)
            if target is not None:
                _submit_deferred_callback(
                    target,
                    getattr(item, "_args", ()),
                    getattr(item, "_kwargs", None),
                )
                return
        if callable(item) and not isinstance(item, threading.Thread):
            _submit_deferred_callback(item)
            return
        # Unknown shape: keep upstream behaviour.
        super().append(item)


_install_pending_callbacks_lock = threading.Lock()


def _install_pooled_pending_callbacks(transport):
    """Swap Transport.pending_callbacks for the pooled list (idempotent).

    Handover order matters because RNS's jobloop may be draining the old list
    concurrently (`while Transport.pending_callbacks: ...pop(0).start()`):
    the pooled list is published *first*, so new appends never land in the
    old list. The leftover entries are then claimed one at a time with the
    atomic `list.pop(0)`. Each entry is taken exactly once, either by us
    (and run on the pool) or by the jobloop (and started as a thread), so no
    callback can run twice.
    """
    if transport is None:
        return
    try:
        with _install_pending_callbacks_lock:
            current = getattr(transport, "pending_callbacks", None)
            if current is None or isinstance(current, _PooledCallbackList):
                return
            pooled = _PooledCallbackList()
            transport.pending_callbacks = pooled
            while True:
                try:
                    item = current.pop(0)
                except IndexError:
                    break
                pooled.append(item)
    except Exception as e:  # noqa: BLE001 — never block backend start on this
        RNS.log(
            f"event_bridge: couldn't install pooled RNS callback dispatch: {e}",
            RNS.LOG_WARNING,
        )


def _reset_deferred_callbacks():
    """Discard deferred callbacks queued against a stopped stack."""
    while True:
        try:
            _callback_queue.get_nowait()
        except queue.Empty:
            return
        else:
            _callback_queue.task_done()


def _retire_announce_handlers(handlers, action):
    """Best-effort retire of announce handlers from RNS.Transport.

    Handlers owned by this module are marked inactive first so an invocation
    already snapshot by RNS dispatch cannot enqueue after retirement. RNS
    removal is best-effort, matching the teardown contract; an orphan left in
    the table remains an inactive no-op instead of a duplicate emitter.
    """
    for handler in handlers:
        setattr(handler, "_active", False)
        try:
            RNS.Transport.deregister_announce_handler(handler)
        except Exception as e:  # noqa: BLE001 — best-effort
            RNS.log(f"event_bridge: {action} failed: {e}", RNS.LOG_ERROR)


def register_callbacks(
    rns_transport,
    lxmf_router,
    on_announce,
    on_packet,
    on_link_event,
    on_lxmf_delivery,
    on_lxmf_failure,
    on_rnode_availability=None,
):
    """Wire the Kotlin event sinks into upstream RNS/LXMF.

    Called at backend init and re-entered when a coincident initializer finds
    the stack already running. `rns_transport` is `RNS.Transport` (the class,
    used statically by RNS) and `lxmf_router` is the live LXMRouter.
    """
    global _on_announce, _on_packet, _on_link_event, _on_lxmf_delivery, _on_lxmf_failure
    global _on_rnode_availability, _rnode_available
    global _rns_transport, _lxmf_router, _announce_handlers

    _on_packet = on_packet
    _on_link_event = on_link_event
    _on_lxmf_delivery = on_lxmf_delivery
    _on_lxmf_failure = on_lxmf_failure
    with _rnode_registry_lock:
        _on_rnode_availability = on_rnode_availability
        _rnode_available = False
        _publish_rnode_availability_locked()
    _rns_transport = rns_transport
    _lxmf_router = lxmf_router

    # Global registrations: announce handlers + LXMF delivery callback.
    # One handler per tracked aspect — RNS only delivers announces whose
    # embedded name hash matches the handler's aspect_filter, so unrelated
    # traffic never enters the dispatch queue at all.
    # Run RNS's per-announce handler callbacks on a bounded worker pool
    # instead of one fresh OS thread each (COLUMBA-DP / columba#1228).
    _install_pooled_pending_callbacks(getattr(RNS, "Transport", None))

    # Idempotent re-wiring. A second initialize() against an already-running
    # stack (the :reticulum service self-init racing the UI init) and a
    # recreated backend both re-enter register_callbacks against the same
    # live RNS.Transport. RNS dedupes announce handlers by *instance identity*,
    # and fresh _AnnounceHandler instances stack per call, so each announce
    # matched one handler per registration and the bridge emitted it once per
    # registration — measured as 2x announce receipts per launch on the python
    # flavor (docs/battery-plans/18-diagnostics-results.md finding F1:
    # duplicate notification posts + service replay-skips).
    #
    # Reuse the existing handler for each tracked aspect rather than replacing
    # the whole batch: re-registering an existing instance is identity-
    # idempotent (and repairs a reset/recreated Transport), while removing
    # live handlers first opens an empty-bucket window where RNS dispatch
    # silently drops announces. Fresh instances are created only for aspects
    # absent from the tracked batch, and stale/extra handlers are retired
    # after the tracked aspects are live. Do NOT fence the dispatch queue —
    # the stack did not stop, so already-queued announces still belong to
    # this process. `_on_announce` is installed under the same lock as the
    # generation fence so the worker validates generation and captures the
    # sink atomically (see `_current_announce_callback`).
    with _announce_registration_lock:
        _on_announce = on_announce
        existing = {}
        for handler in _announce_handlers:
            existing.setdefault(getattr(handler, "aspect_filter", None), handler)

        next_batch = []
        for aspect in _KNOWN_ASPECTS:
            handler = existing.get(aspect)
            if handler is None:
                handler = _AnnounceHandler(aspect)
            else:
                setattr(handler, "_active", True)
            next_batch.append(handler)
            RNS.Transport.register_announce_handler(handler)

        stale = [handler for handler in _announce_handlers if handler not in next_batch]
        if stale:
            _retire_announce_handlers(stale, "re-register deregister")
        _announce_handlers = next_batch

    if lxmf_router is not None:
        lxmf_router.register_delivery_callback(_lxmf_delivery_callback)
        # If the host already pushed a cap in this process (in-process
        # backend restart / reconnect), re-apply it to the fresh router so
        # the built-in 1000 KB default doesn't silently return (columba#1106).
        # In a fresh process this is a no-op: the router keeps LXMF's
        # conservative default until the host pushes the persisted cap.
        _apply_incoming_limit_to_router()

    RNS.log("event_bridge: callbacks registered", RNS.LOG_DEBUG)


def deregister_callbacks():
    """Tear-down counterpart to register_callbacks(). Best-effort."""
    global _announce_handlers, _lxmf_router
    _reset_deferred_callbacks()
    # Fence and retire under the registration lock so a concurrent re-wire
    # cannot leave a fresh batch live across teardown. Retire handlers before
    # bumping/draining the generation: an invocation already past `_active`
    # still carries the handler's immutable old generation and is dropped by
    # the final dispatch fence, while items still in the queue are drained.
    with _announce_registration_lock:
        _retire_announce_handlers(_announce_handlers, "deregister")
        _announce_handlers = []
        _reset_announce_dispatch()
    _lxmf_router = None


# --- LXST telephony callback bridges ---------------------------------------
# Per-Destination / per-Link callbacks that upstream RNS invokes on its
# internal threads. Kotlin objects aren't directly callable from Python, so
# these wrap a Kotlin callback as a Python closure with the signature
# upstream expects (same pattern as make_link_packet_handler above).


def make_link_established_handler(on_established):
    """`RNS.Destination.set_link_established_callback(cb)` — `cb(link)`."""
    def _handler(link):
        try:
            on_established.onEvent(link)
        except Exception as e:  # noqa: BLE001 — must not escape onto the RNS thread
            RNS.log(f"event_bridge: link-established dispatch failed: {e}", RNS.LOG_ERROR)
    return _handler


def make_remote_identified_handler(on_identified):
    """`RNS.Link.set_remote_identified_callback(cb)` — `cb(link, identity)`."""
    def _handler(link, identity):
        try:
            on_identified.onEvent(link, identity)
        except Exception as e:  # noqa: BLE001 — must not escape onto the RNS thread
            RNS.log(f"event_bridge: remote-identified dispatch failed: {e}", RNS.LOG_ERROR)
    return _handler


def make_link_closed_handler(on_closed):
    """`RNS.Link.set_link_closed_callback(cb)` — `cb(link)`."""
    def _handler(link):
        try:
            on_closed.onEvent(link)
        except Exception as e:  # noqa: BLE001 — must not escape onto the RNS thread
            RNS.log(f"event_bridge: link-closed dispatch failed: {e}", RNS.LOG_ERROR)
    return _handler


_destination_resolver = None


def install_destination_resolver(java_resolver):
    """Install the Kotlin-owned coordinator for outbound delivery destinations."""
    global _destination_resolver
    _destination_resolver = java_resolver


def uninstall_destination_resolver():
    """Release the Kotlin destination resolver during runtime shutdown."""
    global _destination_resolver
    _destination_resolver = None


def stop_lxmf_router(router):
    """Stop router scheduling and let upstream RNS reap its stamp workers."""
    import time
    import RNS.Stamps

    if router is None:
        return

    try:
        router.exit_handler()
    finally:
        for message_id in list(router.pending_deferred_stamps):
            router.cancel_outbound(message_id)

        # Expansion precedes registration in active_jobs, and a message may
        # generate a second propagation stamp. Keep signalling upstream until
        # the deferred worker and every active RNS job finish.
        while True:
            for message_id in list(RNS.Stamps.active_jobs):
                RNS.Stamps.cancel_work(message_id)
            if router.stamp_gen_lock.acquire(timeout=0.05):
                router.stamp_gen_lock.release()
                if not RNS.Stamps.active_jobs:
                    break
            time.sleep(0.05)


# --- Per-Link packet bridge ------------------------------------------------

def make_link_packet_handler(on_packet):
    """Wrap a Kotlin `PyEventCallback` as an `RNS.Link` packet callback.

    `RNS.Link.set_packet_callback` expects a `callback(message, packet)`
    callable and invokes it on a fresh thread with `message` = the decrypted
    plaintext bytes. Kotlin objects are not directly callable from Python, so
    this returns a Python closure that forwards `message` to
    `on_packet.onEvent(message)`. The Kotlin side (`PythonNetworkTransport`)
    demuxes single-byte LXST signalling frames from multi-byte audio frames.

    This is the LXST-voice sibling of `register_callbacks`' per-object
    callbacks — used by `:rns-host`'s `PythonNetworkTransport` to bridge an
    `RNS.Link`'s inbound packets into lxst-kt's `PacketRouter`.
    """
    def _handler(message, packet):  # noqa: ARG001 — `packet` unused; RNS passes it
        _emit(on_packet, message)
    return _handler


# --- Per-LXMessage outbound delivery / failure -----------------------------

def attach_lxmessage_callbacks(
    lxmessage,
    on_delivered,
    on_failed,
    on_retrying_propagated=None,
    try_propagation_on_fail=False,
    originating_identity_hash=None,
):
    """Wire per-LXMessage delivery + failure callbacks for an outbound message.

    LXMF tracks outbound delivery and failure *per-LXMessage*, not router-wide:
    `LXMessage.register_delivery_callback` fires when the message's delivery
    proof arrives (the packet proof for an OPPORTUNISTIC send, the link ack for
    a DIRECT send), `register_failed_callback` when it fails. Both are invoked
    as `callback(lxmessage)`.

    `PythonRnsLxmf` calls this right before `handle_outbound()` for every
    message it sends — without it the Kotlin side never learns a sent message
    was delivered or failed, so the delivery-status flow stays silent (no
    delivery proofs surface in the UI). Success vs failure is implied by which
    Kotlin `PyEventCallback` fires; delivery payloads include the message hash,
    LXMF state, effective method, and desired method so recipient proof remains
    authoritative after fallback repacks the shared message object.

    **try_propagation_on_fail (Sideband pattern)** — when set, the LXMessage
    is tagged so the failed-callback rebuilds it as PROPAGATED and re-routes
    it through `LXMRouter.handle_outbound` instead of reporting failure. This
    mirrors Sideband's `core.message_notification` retry block (see
    `Sideband/sbapp/sideband/core.py:4440`) and the `release/v0.10.x`
    `reticulum_wrapper._on_message_failed` port. The retry fires
    `on_retrying_propagated` (so the UI can show "retrying via propagation"
    status); the second failure — after the propagation retry attempt — fires
    `on_failed` for real, mirroring upstream's "give up after one retry"
    behaviour. Requires a configured outbound propagation node; falls through
    to plain failure when none is set.
    """
    attempt_lock = threading.RLock()
    attempt_state = {"value": "primary"}

    def _attempt_payload(msg, **values):
        return {
            "hash": _hex(getattr(msg, "hash", None)),
            "originating_identity_hash": originating_identity_hash,
            **values,
        }

    def _delivered(msg):
        msg_hash_hex = _hex(getattr(msg, "hash", None))
        state = getattr(msg, "state", None)
        method = getattr(msg, "method", None)
        desired = getattr(msg, "desired_method", None)
        payload = _attempt_payload(
            msg,
            state=state if state is not None else -1,
            method=method if method is not None else -1,
            desired_method=desired if desired is not None else -1,
        )
        with attempt_lock:
            is_delivered = state == LXMF.LXMessage.DELIVERED
            is_propagated = not is_delivered and (
                method == LXMF.LXMessage.PROPAGATED
                or (method is None and desired == LXMF.LXMessage.PROPAGATED)
            )
            if attempt_state["value"] == "delivered" or (
                is_propagated and attempt_state["value"] == "propagated"
            ):
                return
            attempt_state["value"] = "propagated" if is_propagated else "delivered"
            RNS.log(
                f"event_bridge: _delivered fired for {msg_hash_hex} "
                f"(state={state}, method={method}, desired={desired})",
                RNS.LOG_DEBUG,
            )
            _emit(on_delivered, payload)

    def _fallback_failed(msg):
        with attempt_lock:
            if attempt_state["value"] not in ("delivered", "failed"):
                attempt_state["value"] = "failed"
                _emit(on_failed, _attempt_payload(msg))

    def _failed(msg):
        captured_router = _lxmf_router
        with attempt_lock:
            state = attempt_state["value"]
            if state in ("delivered", "failed", "scheduled", "admitted"):
                return
            if state in ("submitted", "propagated"):
                attempt_state["value"] = "failed"
                _emit(on_failed, _attempt_payload(msg))
                return
            if not (
                getattr(msg, "try_propagation_on_fail", False)
                and msg.state != LXMF.LXMessage.CANCELLED
                and captured_router is not None
                and getattr(captured_router, "outbound_propagation_node", None) is not None
                and getattr(msg, "desired_method", None) != LXMF.LXMessage.PROPAGATED
            ):
                attempt_state["value"] = "failed"
                _emit(on_failed, _attempt_payload(msg))
                return
            attempt_state["value"] = "scheduled"

        def _submit_propagated():
            with attempt_lock:
                if attempt_state["value"] != "scheduled" or _lxmf_router is not captured_router:
                    return
                msg._columba_propagation_retry_attempted = True
                msg.try_propagation_on_fail = False
                msg.delivery_attempts = 0
                msg.packed = None
                msg.propagation_packed = None
                msg.propagation_stamp = None
                msg.defer_propagation_stamp = True
                msg.desired_method = LXMF.LXMessage.PROPAGATED
                msg.register_failed_callback(_fallback_failed)
                attempt_state["value"] = "admitted"
                _emit(on_retrying_propagated, _attempt_payload(msg))

            try:
                captured_router.handle_outbound(msg)
            except Exception as e:  # noqa: BLE001
                RNS.log(
                    f"event_bridge: propagation retry failed: {e}",
                    RNS.LOG_ERROR,
                )
                with attempt_lock:
                    _fallback_failed(msg)
            else:
                with attempt_lock:
                    if attempt_state["value"] == "admitted":
                        attempt_state["value"] = "submitted"
                RNS.log(
                    "event_bridge: DIRECT delivery failed, retrying via propagation node",
                    RNS.LOG_DEBUG,
                )

        if not _enqueue_fallback(_submit_propagated):
            with attempt_lock:
                if attempt_state["value"] == "scheduled":
                    attempt_state["value"] = "failed"
                    _emit(on_failed, _attempt_payload(msg))

    # Tag the LXMessage so the failed callback can see the intent. Upstream
    # Sideband uses this same attribute; LXMF does not read it itself, so the
    # tag is benign on stock upstream and only consumed by this callback.
    if try_propagation_on_fail:
        try:
            lxmessage.try_propagation_on_fail = True
        except Exception as e:  # noqa: BLE001
            RNS.log(
                f"event_bridge: could not tag try_propagation_on_fail: {e}",
                RNS.LOG_DEBUG,
            )

    lxmessage.register_delivery_callback(_delivered)
    lxmessage.register_failed_callback(_failed)


# --- Accessors for the per-object callbacks -------------------------------
# RNS packet/link callbacks are set per-Destination / per-Link, and LXMF
# delivery failure is a per-LXMessage `failed_callback`. The Kotlin sub-impls
# fetch these and attach them where they construct the relevant objects.

def packet_callback():
    return _on_packet


def link_event_callback():
    return _on_link_event


def lxmf_failure_callback():
    return _on_lxmf_failure


# --- NomadNet request-response capture ------------------------------------
# Upstream `Resource.assemble` closes the temp file backing
# `RequestReceipt.response` synchronously after the response callback returns
# — a later read from Kotlin's poll loop sees
# `ValueError: I/O operation on closed file`. The fix has to be Python-side
# because `receipt.response` for a file-response is a Python file object, and
# only Python can call `.read()` on it before upstream closes it.
#
# Everything else (state, polling, error mapping) lives in
# `PythonRnsNomadnet.kt`. This helper is the minimum-viable Python:
# a dict holding the snapshot + two closures suitable for
# `Link.request(response_callback=..., failed_callback=...)`.

def make_nomadnet_response_capture():
    # SimpleNamespace exposes `cap.done`-style attribute access — Chaquopy's
    # `pyObject["key"]` from Kotlin maps to `__getattr__`, NOT `__getitem__`.
    # A plain dict here would silently read null on every Kotlin-side lookup
    # and the poll loop would never see completion.
    from types import SimpleNamespace
    cap = SimpleNamespace(
        done=False,
        response_bytes=None,
        # True iff the upstream `RequestReceipt.metadata` was non-None — the
        # "/file/ response" signal. NomadNet sets metadata on file responses
        # only (NomadNet node.py `Request.file_handler`); `/page/` responses
        # leave it None. The Kotlin consumer keys "render as file" on this
        # flag, independent of whether a `"name"` key was present.
        has_metadata=False,
        # Server-advertised file name bytes from the metadata dict's `"name"`
        # key (utf-8). Empty bytes when the metadata dict has no `"name"` key,
        # or when `has_metadata` is False. Replaces the previous
        # `metadata_bytes` (a msgpack-roundtripped blob) — upstream
        # `RequestReceipt.metadata` is already a Python dict at the property
        # accessor, so packing it just to make Kotlin unpack it on-device was
        # unnecessary work. The Kotlin consumer
        # (`PythonRnsNomadnet.buildPageResult`) only ever needed the name.
        metadata_name_bytes=b"",
        # True iff the server's response value was exactly `False` — the
        # explicit deny signal upstream NomadNet nodes send for gated
        # requests (Node.py serve_media returning False, 3028301). Kept
        # separate from response_bytes so the deny never reaches Kotlin as
        # the mangled literal b"False".
        denied=False,
        error=None,
    )

    def _on_response(receipt):
        try:
            r = getattr(receipt, "response", None)
            if r is False:
                cap.denied = True
            elif hasattr(r, "read"):
                cap.response_bytes = r.read()
            elif isinstance(r, (bytes, bytearray)):
                cap.response_bytes = bytes(r)
            else:
                cap.response_bytes = b"" if r is None else bytes(str(r), "utf-8")
            # Extract just the server-advertised file name from the metadata
            # dict. Upstream RNS exposes `receipt.metadata` as the unpacked
            # dict (msgpack happens lazily inside the property accessor), so
            # we read `m["name"]` directly. v0.10.x reference behavior:
            # python/rns_api.py:_save_file_response — name defaults to
            # b"download" when the key is absent; bytes are decoded
            # utf-8/errors="replace" on the Kotlin side.
            m = getattr(receipt, "metadata", None)
            if m is not None:
                cap.has_metadata = True
            if isinstance(m, dict):
                name_raw = m.get("name", b"")
                if isinstance(name_raw, bytes):
                    cap.metadata_name_bytes = bytes(name_raw)
                elif isinstance(name_raw, str):
                    cap.metadata_name_bytes = name_raw.encode("utf-8")
                else:
                    cap.metadata_name_bytes = str(name_raw).encode("utf-8")
        except Exception as e:  # noqa: BLE001
            cap.error = str(e)
        finally:
            cap.done = True

    def _on_failed(receipt):
        cap.error = "request_failed"
        cap.done = True

    cap.on_response = _on_response
    cap.on_failed = _on_failed
    return cap

