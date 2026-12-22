#!/usr/bin/env python3
"""Host-side private Reticulum announce workload generator.

Builds a private Reticulum TCP server with synthetic, seed-derived LXMF
delivery, LXMF propagation and LXST telephony destinations. It emits a
deterministic announce schedule for quiet, steady or bursty arms, verifies the
fixture and schedule, requires at least one connected private client before
measuring, and sends fresh control announces outside the measured window.
Nothing here changes production code, Reticulum or LXMF source, or uses real
peer data.

Prerequisites: the pinned RNS/LXMF Python environment from ``setup_env.sh``.
Run the script with that venv interpreter. The phone must connect to this
private TCP server on the loopback address via adb reverse using a disposable
profile and private Reticulum configuration; do not point it at a public
backbone.

The host verifies client count, online interface, sent packet count and
interface transmit bytes. Delivery of the emitted announces over the private
TCP link is additionally exercised by ``test_private_workload.py`` in a
loopback receiver subprocess. The host cannot prove the phone's app admitted
every announce; use device collector markers and MessageCollector receipts for
device-side receipt/admission evidence.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
import platform
import re
import shutil
import sys
import tempfile
import time
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

sys.dont_write_bytecode = True

SCRIPT_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPT_DIR.parents[2]

RATE_PER_S = 1.2
BURST_SIZE = 12
BURST_INTERVAL_S = 10.0
DEFAULT_PEER_COUNT = 48
DEFAULT_PORT = 47555
SERVER_NAME = "columba-private-workload"

REQUIRED_ASPECTS = (
    "lxmf.delivery",
    "lxmf.propagation",
    "lxst.telephony",
)
ASPECT_CYCLE = (
    "lxmf.delivery",
    "lxmf.delivery",
    "lxmf.propagation",
    "lxst.telephony",
)
ASPECT_TOKENS = {
    "lxmf.delivery": ("lxmf", "delivery"),
    "lxmf.propagation": ("lxmf", "propagation"),
    "lxst.telephony": ("lxst", "telephony"),
}


def peer_specs(seed: int, peer_count: int = DEFAULT_PEER_COUNT) -> list[dict[str, Any]]:
    """Deterministic synthetic peer specs; private material stays in-process."""
    specs: list[dict[str, Any]] = []
    for index in range(peer_count):
        aspect = ASPECT_CYCLE[index % len(ASPECT_CYCLE)]
        display_name = f"fixture-{seed}-{index:04d}"
        material = hashlib.sha512(
            f"columba-private-workload-peer:{seed}:{index}".encode("utf-8")
        ).hexdigest()
        specs.append(
            {
                "index": index,
                "aspect": aspect,
                "display_name": display_name,
                "material_hex": material,
            }
        )
    return specs


def public_peer_descriptors(peers: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Strip synthetic private key material before recording manifests."""
    keys = ("index", "aspect", "display_name", "identity_hash", "destination_hash")
    return [
        {key: peer[key] for key in keys if key in peer}
        for peer in peers
    ]


def fixture_spec_digest(specs: list[dict[str, Any]]) -> str:
    """Digest deterministic peer specs before RNS hash derivation."""
    canonical = [
        {
            "index": spec["index"],
            "aspect": spec["aspect"],
            "display_name": spec["display_name"],
        }
        for spec in specs
    ]
    return hashlib.sha256(
        json.dumps(canonical, separators=(",", ":"), sort_keys=True).encode("utf-8")
    ).hexdigest()


def fixture_digest(peers: list[dict[str, Any]]) -> str:
    """Digest public fixture descriptors including RNS destination/identity hashes."""
    canonical = public_peer_descriptors(peers)
    return hashlib.sha256(
        json.dumps(canonical, separators=(",", ":"), sort_keys=True).encode("utf-8")
    ).hexdigest()


def schedule_digest(events: list[dict[str, Any]]) -> str:
    """Digest the deterministic event order and offsets."""
    canonical = [
        {
            "seq": event["seq"],
            "offset_s": round(float(event["offset_s"]), 9),
            "peer_index": event["peer_index"],
            "aspect": event["aspect"],
            "destination_hash": event.get("destination_hash"),
        }
        for event in events
    ]
    return hashlib.sha256(
        json.dumps(canonical, separators=(",", ":"), sort_keys=True).encode("utf-8")
    ).hexdigest()


def build_schedule(
    arm: str,
    duration_s: float,
    rate_per_s: float = RATE_PER_S,
    burst_size: int = BURST_SIZE,
    burst_interval_s: float = BURST_INTERVAL_S,
    peers: list[dict[str, Any]] | None = None,
) -> list[dict[str, Any]]:
    """Build deterministic announce offsets inside ``[0, duration_s]``.

    ``quiet`` has no in-window events (controls are sent outside the window).
    ``steady`` emits ``round(rate * duration)`` events at evenly spaced offsets
    with the same mean rate. ``bursty`` groups the same total events into
    bursts of ``burst_size`` at ``burst_interval_s`` spacing; the final burst
    must finish inside the window or a ``ValueError`` is raised.
    """
    if arm not in ("quiet", "steady", "bursty"):
        raise ValueError(f"unsupported arm: {arm}")
    if duration_s <= 0:
        raise ValueError("duration must be positive")
    if rate_per_s <= 0 and arm != "quiet":
        raise ValueError("rate must be positive for steady/bursty arms")
    if burst_size <= 0 or burst_interval_s <= 0:
        raise ValueError("burst size and interval must be positive")
    peer_list = peers or [
        {"index": index, "aspect": ASPECT_CYCLE[index % len(ASPECT_CYCLE)]}
        for index in range(DEFAULT_PEER_COUNT)
    ]
    if not peer_list:
        raise ValueError("at least one peer is required")

    events: list[dict[str, Any]] = []
    if arm == "quiet":
        return events

    total = max(0, int(round(rate_per_s * duration_s)))
    if total == 0:
        return events

    if arm == "steady":
        for seq in range(total):
            offset_s = duration_s * (seq + 0.5) / total
            peer = peer_list[seq % len(peer_list)]
            events.append(
                {
                    "seq": seq,
                    "offset_s": round(offset_s, 9),
                    "peer_index": peer["index"],
                    "aspect": peer["aspect"],
                    "destination_hash": peer.get("destination_hash"),
                }
            )
        return events

    burst_count = max(1, int(math.ceil(total / burst_size)))
    start_offset = min(0.5, burst_interval_s * 0.25)
    spacing = min(0.05, max(0.000001, burst_interval_s * 0.2 / max(1, burst_size)))
    last_remaining = total - (burst_count - 1) * burst_size
    last_offset = (
        start_offset
        + (burst_count - 1) * burst_interval_s
        + (last_remaining - 1) * spacing
    )
    if last_offset >= duration_s:
        raise ValueError(
            f"burst interval {burst_interval_s:g}s places the final burst at "
            f"{last_offset:g}s, outside duration {duration_s:g}s"
        )
    seq = 0
    for burst_index in range(burst_count):
        remaining = min(burst_size, total - seq)
        if remaining <= 0:
            break
        burst_start = burst_index * burst_interval_s + start_offset
        for within_burst in range(remaining):
            offset_s = burst_start + within_burst * spacing
            peer = peer_list[seq % len(peer_list)]
            events.append(
                {
                    "seq": seq,
                    "offset_s": round(offset_s, 9),
                    "peer_index": peer["index"],
                    "aspect": peer["aspect"],
                    "destination_hash": peer.get("destination_hash"),
                }
            )
            seq += 1
    return events


def schedule_aspect_counts(events: list[dict[str, Any]]) -> dict[str, int]:
    counts = {aspect: 0 for aspect in REQUIRED_ASPECTS}
    for event in events:
        aspect = event.get("aspect")
        if aspect in counts:
            counts[aspect] += 1
    return counts


def repo_pins() -> dict[str, Any]:
    gradle = REPO_ROOT / "rns-backend-py" / "build.gradle.kts"
    if not gradle.exists():
        return {}
    text = gradle.read_text(encoding="utf-8")
    get_sha = lambda repo: re.search(  # noqa: E731
        rf"git\+https://github\.com/[^\"]*?/{re.escape(repo)}(?:\.git)?@([0-9a-f]{{40}})",
        text,
    )
    get_cfg = lambda name: re.search(  # noqa: E731
        rf'buildConfigField\("String", "{name}", "\\"([^\\"]+)\\"', text
    )
    rns_sha = get_sha("Reticulum")
    lxmf_sha = get_sha("LXMF")
    rns_ver = get_cfg("PY_RNS_VERSION")
    lxmf_ver = get_cfg("PY_LXMF_VERSION")
    if not (rns_sha and lxmf_sha and rns_ver and lxmf_ver):
        return {}
    return {
        "rns_sha": rns_sha.group(1),
        "lxmf_sha": lxmf_sha.group(1),
        "rns_version": rns_ver.group(1).split()[0],
        "lxmf_version": lxmf_ver.group(1).split()[0],
    }


def git_head() -> str | None:
    try:
        import subprocess

        return subprocess.check_output(
            ["git", "rev-parse", "HEAD"], cwd=REPO_ROOT, text=True
        ).strip()
    except Exception:
        return None


def _load_rns() -> tuple[Any, Any]:
    try:
        import LXMF  # noqa: PLC0415
        import RNS  # noqa: PLC0415
    except ImportError as error:
        raise RuntimeError(
            "Pinned RNS/LXMF wheels are not importable. Run setup_env.sh and use "
            "the resulting interpreter; see scripts/diagnostics/python-profiling/README.md"
        ) from error
    return RNS, LXMF


def verify_environment(rns: Any, lxmf: Any) -> dict[str, Any]:
    pins = repo_pins()
    actual_rns = getattr(rns, "__version__", None)
    actual_lxmf = getattr(lxmf, "__version__", None)
    if pins:
        if actual_rns != pins["rns_version"]:
            raise RuntimeError(
                f"RNS version mismatch: expected {pins['rns_version']}, got {actual_rns}"
            )
        if actual_lxmf != pins["lxmf_version"]:
            raise RuntimeError(
                f"LXMF version mismatch: expected {pins['lxmf_version']}, got {actual_lxmf}"
            )
    else:
        raise RuntimeError("could not read RNS/LXMF pins from rns-backend-py/build.gradle.kts")
    return {
        "pins": pins,
        "rns_version": actual_rns,
        "lxmf_version": actual_lxmf,
        "rns_file": str(Path(rns.__file__).resolve()),
        "lxmf_file": str(Path(lxmf.__file__).resolve()),
        "python_version": sys.version.split()[0],
        "python_executable": sys.executable,
        "platform": platform.platform(),
        "processor": platform.machine(),
        "git_head": git_head(),
    }


def write_rns_config(config_dir: Path, listen_ip: str, listen_port: int) -> Path:
    if listen_ip != "127.0.0.1" or not 1 <= listen_port <= 65535:
        raise ValueError("Use loopback and a valid TCP port")
    config_dir.mkdir(mode=0o700, parents=True, exist_ok=True)
    if any(config_dir.iterdir()):
        raise FileExistsError("Use a new, empty lab directory")
    config_path = config_dir / "config"
    with config_path.open("x", encoding="utf-8") as output:
        output.write(
            "\n".join(
                [
                    "[reticulum]",
                    "enable_transport = No",
                    "share_instance = No",
                    "",
                    "[logging]",
                    "loglevel = 2",
                    "",
                    "[stamps]",
                    "stamp_destinations = No",
                    "",
                    "[interfaces]",
                    f"[[{SERVER_NAME}]]",
                    "type = TCPServerInterface",
                    "enabled = Yes",
                    f"listen_ip = {listen_ip}",
                    f"listen_port = {listen_port}",
                    "outgoing = Yes",
                    "",
                ]
            )
        )
    return config_path


def build_rns_fixture(rns: Any, lxmf: Any, seed: int, peer_count: int) -> list[dict[str, Any]]:
    """Materialize deterministic synthetic identities and RNS destinations."""
    specs = peer_specs(seed, peer_count)
    peers: list[dict[str, Any]] = []
    for spec in specs:
        identity_bytes = bytes.fromhex(spec["material_hex"])
        identity = rns.Identity.from_bytes(identity_bytes)
        if identity is None:
            raise RuntimeError(f"synthetic identity rejected for peer {spec['index']}")
        tokens = ASPECT_TOKENS[spec["aspect"]]
        destination = rns.Destination(
            identity,
            rns.Destination.IN,
            rns.Destination.SINGLE,
            *tokens,
        )
        peers.append(
            {
                "index": spec["index"],
                "aspect": spec["aspect"],
                "display_name": spec["display_name"],
                "identity_hash": identity.hash.hex(),
                "destination_hash": destination.hash.hex(),
                "identity": identity,
                "destination": destination,
                "lxmf_marker": lxmf,
            }
        )
    return peers


def app_data_for_peer(peer: dict[str, Any], timebase_s: int, rns: Any, lxmf: Any) -> bytes:
    """Build valid announce app_data for delivery, propagation or telephony."""
    from RNS.vendor import umsgpack  # noqa: PLC0415

    lxmf_mod = lxmf.LXMF
    display_name = peer["display_name"].encode("utf-8")
    aspect = peer["aspect"]
    if aspect == "lxmf.delivery":
        return umsgpack.packb(
            [display_name, None, [lxmf_mod.SF_COMPRESSION], None]
        )
    if aspect == "lxmf.propagation":
        metadata = {
            lxmf_mod.PN_META_IMPL_NAME: "columba-private-workload",
            lxmf_mod.PN_META_VERSION: "fixture",
            lxmf_mod.PN_META_NAME: display_name,
        }
        app_data = umsgpack.packb(
            [
                False,
                int(timebase_s),
                True,
                10000,
                50000,
                [0, 0, 0],
                metadata,
                [0.0, 0.0, 0.0],
            ]
        )
        if not lxmf_mod.pn_announce_data_is_valid(app_data):
            raise RuntimeError(
                f"synthetic propagation announce data invalid for peer {peer['index']}"
            )
        return app_data
    if aspect == "lxst.telephony":
        # LXST announces carry a legacy display-name app_data payload.
        return display_name
    raise RuntimeError(f"unsupported aspect: {aspect}")


def find_server(rns: Any) -> Any:
    for interface in rns.Transport.interfaces:
        if getattr(interface, "name", None) == SERVER_NAME:
            return interface
    return None


def wait_for_clients(server: Any, required: int, timeout_s: float) -> tuple[int, bool]:
    deadline = time.monotonic() + max(0.0, timeout_s)
    while time.monotonic() < deadline:
        if server.clients >= required:
            return server.clients, True
        time.sleep(0.1)
    return server.clients, server.clients >= required


def send_announce(
    peer: dict[str, Any],
    app_data: bytes,
    rns: Any,
    lxmf: Any,
) -> tuple[bool, str | None, str | None]:
    """Emit one announce immediately and report packet/packet-hash evidence."""
    try:
        packet = peer["destination"].announce(
            app_data=app_data, send=False
        )
        if packet is None or packet is False:
            return False, "announce packet not built", None
        result = packet.send()
        if result is False:
            return False, "packet.send returned False", None
        packet_hash = (
            packet.packet_hash.hex()
            if getattr(packet, "packet_hash", None) is not None
            else None
        )
        return True, None, packet_hash
    except Exception as error:  # noqa: BLE001 - report verification failure
        return False, f"{type(error).__name__}: {error}", None


def build_verification(
    *,
    arm: str,
    duration_s: float,
    rate_per_s: float,
    burst_size: int,
    burst_interval_s: float,
    seed: int,
    peer_count: int,
    peers: list[dict[str, Any]],
    specs: list[dict[str, Any]],
    schedule: list[dict[str, Any]],
    expected_fixture_digest: str,
    expected_schedule_digest: str,
    server_online: bool,
    required_clients: int,
    clients_before: int,
    clients_after: int,
    events_sent: list[dict[str, Any]],
    controls: list[dict[str, Any]],
    tx_bytes_before: int | None,
    tx_bytes_after: int | None,
    announce_txc_before: int | None,
    announce_txc_after: int | None,
) -> dict[str, Any]:
    issues: list[str] = []
    fixture_aspect_counts = {aspect: 0 for aspect in REQUIRED_ASPECTS}
    for peer in peers:
        if peer["aspect"] in fixture_aspect_counts:
            fixture_aspect_counts[peer["aspect"]] += 1
    fixture_ok = (
        len(peers) == peer_count
        and len({peer["destination_hash"] for peer in peers}) == peer_count
        and len({peer["identity_hash"] for peer in peers}) == peer_count
        and all(fixture_aspect_counts[aspect] > 0 for aspect in REQUIRED_ASPECTS)
        and fixture_digest(peers) == expected_fixture_digest
    )
    if not fixture_ok:
        issues.append("fixture_verification_failed")

    scheduled_offset_ok = all(
        0.0 <= float(event["offset_s"]) <= duration_s for event in schedule
    )
    if arm == "quiet":
        expected_event_count = 0
    else:
        expected_event_count = max(0, int(round(rate_per_s * duration_s)))
    schedule_ok = (
        len(schedule) == expected_event_count
        and scheduled_offset_ok
        and schedule_digest(schedule) == expected_schedule_digest
    )
    if arm == "bursty":
        if len(schedule) != expected_event_count:
            schedule_ok = False
    if not schedule_ok:
        issues.append("schedule_verification_failed")

    aspect_counts = schedule_aspect_counts(schedule)
    aspect_mix_applicable = arm != "quiet"
    aspect_mix_verified = (
        all(aspect_counts[aspect] > 0 for aspect in REQUIRED_ASPECTS)
        if aspect_mix_applicable
        else True
    )
    if not aspect_mix_verified:
        issues.append("schedule_missing_required_aspect")

    events_sent_ok = (
        len(events_sent) == len(schedule)
        and all(event["sent"] for event in events_sent)
    )
    if not events_sent_ok:
        issues.append("scheduled_events_not_all_sent")
    actual_offsets_ok = all(
        0.0 <= float(event["actual_offset_s"]) <= duration_s for event in events_sent
    )
    if not actual_offsets_ok:
        issues.append("scheduled_event_sent_outside_window")

    controls_expected = 2
    controls_sent = sum(1 for control in controls if control["sent"])
    controls_ok = len(controls) == controls_expected and controls_sent == controls_expected
    if not controls_ok:
        issues.append("control_events_not_all_sent")
    pre_controls = [control for control in controls if control["role"] == "pre"]
    post_controls = [control for control in controls if control["role"] == "post"]
    pre_outside = bool(pre_controls) and all(
        float(control["offset_s"]) < 0.0 for control in pre_controls
    )
    post_outside = bool(post_controls) and all(
        float(control["offset_s"]) >= duration_s for control in post_controls
    )
    controls_outside_window = pre_outside and post_outside
    if not controls_outside_window:
        issues.append("control_events_not_outside_window")

    interface_online = bool(server_online)
    if not interface_online:
        issues.append("private_interface_not_online")
    clients_connected = (
        required_clients == 0
        or (clients_before >= required_clients and clients_after >= required_clients)
    )
    if required_clients == 0:
        issues.append("no_client_required_flag_means_no_connected_peer_verification")
    if not clients_connected:
        issues.append("required_private_client_not_connected")
    if clients_before < required_clients:
        issues.append("insufficient_clients_before_window")
    if clients_after < required_clients:
        issues.append("insufficient_clients_after_window")

    tx_delta = (
        tx_bytes_after - tx_bytes_before
        if tx_bytes_before is not None and tx_bytes_after is not None
        else None
    )
    txc_delta = (
        announce_txc_after - announce_txc_before
        if announce_txc_before is not None and announce_txc_after is not None
        else None
    )
    traffic_ok = tx_delta is not None and tx_delta > 0
    if not traffic_ok:
        issues.append("no_interface_transmit_bytes_observed")
    expected_total_sends = len(schedule) + controls_expected
    sent_total = sum(1 for event in events_sent if event["sent"]) + controls_sent
    if sent_total != expected_total_sends:
        issues.append("sent_packet_count_mismatch")

    verified = not issues and fixture_ok and schedule_ok and events_sent_ok and controls_ok
    return {
        "fixture_verified": fixture_ok,
        "fixture_spec_digest": fixture_spec_digest(specs),
        "fixture_digest": fixture_digest(peers),
        "fixture_digest_matches": fixture_digest(peers) == expected_fixture_digest,
        "fixture_aspect_counts": fixture_aspect_counts,
        "schedule_verified": schedule_ok,
        "schedule_digest": schedule_digest(schedule),
        "schedule_digest_matches": schedule_digest(schedule) == expected_schedule_digest,
        "schedule_offsets_within_window": scheduled_offset_ok,
        "schedule_aspect_counts": aspect_counts,
        "aspect_mix_applicable": aspect_mix_applicable,
        "aspect_mix_verified": aspect_mix_verified,
        "events_expected": expected_event_count,
        "events_sent": sum(1 for event in events_sent if event["sent"]),
        "events_all_sent": events_sent_ok,
        "actual_event_offsets_within_window": actual_offsets_ok,
        "control_events_expected": controls_expected,
        "control_events_sent": controls_sent,
        "control_events_outside_window": controls_outside_window,
        "interface_online": interface_online,
        "required_clients": required_clients,
        "clients_before": clients_before,
        "clients_after": clients_after,
        "clients_connected": clients_connected,
        "tx_bytes_before": tx_bytes_before,
        "tx_bytes_after": tx_bytes_after,
        "tx_bytes_delta": tx_delta,
        "announce_txc_before": announce_txc_before,
        "announce_txc_after": announce_txc_after,
        "announce_txc_delta": txc_delta,
        "sent_packet_count": sent_total,
        "expected_packet_count": expected_total_sends,
        "issues": issues,
        "verified": verified,
    }


def run_generator(args: argparse.Namespace) -> int:
    rns, lxmf = _load_rns()
    env = verify_environment(rns, lxmf)

    config_dir = (
        Path(args.config_dir).resolve()
        if args.config_dir
        else Path(tempfile.mkdtemp(prefix="columba-private-workload-"))
    )
    cleanup_config = args.config_dir is None and not args.keep_config

    write_rns_config(config_dir, args.listen_ip, args.listen_port)
    try:
        rns.Reticulum(configdir=str(config_dir), loglevel=2)
    except Exception as error:  # noqa: BLE001 - surface startup failure clearly
        print(f"[private-workload] Reticulum startup failed: {error}", file=sys.stderr)
        if cleanup_config:
            shutil.rmtree(config_dir, ignore_errors=True)
        return 2

    rns.Transport.STAMP_DESTINATIONS = False
    rns.Transport.STAMP_PRS = False
    rns.Transport.STAMP_LRS = False

    server = find_server(rns)
    if server is None:
        print("[private-workload] TCP server interface not found", file=sys.stderr)
        if cleanup_config:
            shutil.rmtree(config_dir, ignore_errors=True)
        return 2

    specs = peer_specs(args.seed, args.peers)
    expected_fixture_digest = fixture_spec_digest(specs)
    peers = build_rns_fixture(rns, lxmf, args.seed, args.peers)
    expected_fixture_digest = fixture_digest(peers)
    schedule = build_schedule(
        args.arm,
        args.duration,
        args.rate,
        args.burst_size,
        args.burst_interval,
        peers,
    )
    expected_schedule_digest = schedule_digest(schedule)

    clients, clients_ready = wait_for_clients(
        server, args.require_clients, args.client_wait_s
    )
    clients_before = clients
    tx_bytes_before = server.txb
    announce_txc_before = rns.Transport.announce_txc
    server_online = bool(server.online)
    events_sent: list[dict[str, Any]] = []
    controls: list[dict[str, Any]] = []
    window_start_mono: float | None = None
    window_start_epoch: float | None = None
    window_end_epoch: float | None = None

    if clients_ready:
        pre_peer = peers[0]
        pre_timebase = int(time.time())
        pre_sent_mono = time.monotonic()
        pre_epoch = time.time()
        pre_sent, pre_issue, pre_hash = send_announce(
            pre_peer,
            app_data_for_peer(pre_peer, pre_timebase, rns, lxmf),
            rns,
            lxmf,
        )
        pre_record: dict[str, Any] = {
            "role": "pre",
            "peer_index": pre_peer["index"],
            "aspect": pre_peer["aspect"],
            "destination_hash": pre_peer["destination_hash"],
            "epoch_s": round(pre_epoch, 6),
            "monotonic_s": round(pre_sent_mono, 6),
            "sent": pre_sent,
            "packet_hash": pre_hash,
            "issue": pre_issue,
        }
        if args.pre_control_lead > 0:
            time.sleep(args.pre_control_lead)
        window_start_mono = time.monotonic()
        window_start_epoch = time.time()
        pre_record["offset_s"] = round(pre_sent_mono - window_start_mono, 6)
        controls.append(pre_record)

        timebase = int(window_start_epoch)
        for event in schedule:
            target = window_start_mono + float(event["offset_s"])
            delay = target - time.monotonic()
            if delay > 0:
                time.sleep(delay)
            actual_offset = time.monotonic() - window_start_mono
            peer = peers[event["peer_index"]]
            app_data = app_data_for_peer(peer, timebase, rns, lxmf)
            sent, issue, packet_hash = send_announce(peer, app_data, rns, lxmf)
            events_sent.append(
                {
                    "seq": event["seq"],
                    "scheduled_offset_s": event["offset_s"],
                    "actual_offset_s": round(actual_offset, 6),
                    "peer_index": event["peer_index"],
                    "aspect": event["aspect"],
                    "destination_hash": event["destination_hash"],
                    "sent": sent,
                    "packet_hash": packet_hash,
                    "issue": issue,
                }
            )

        window_end_target = window_start_mono + args.duration
        delay = window_end_target - time.monotonic()
        if delay > 0:
            time.sleep(delay)
        # Plan 18: the boundary snapshot epoch is taken before the post-window
        # control announce, so the control cannot be attributed to the window.
        window_end_epoch = time.time()
        post_peer = peers[min(3, len(peers) - 1)]
        post_timebase = int(time.time())
        post_sent_mono = time.monotonic()
        post_epoch = time.time()
        post_sent, post_issue, post_hash = send_announce(
            post_peer,
            app_data_for_peer(post_peer, post_timebase, rns, lxmf),
            rns,
            lxmf,
        )
        controls.append(
            {
                "role": "post",
                "peer_index": post_peer["index"],
                "aspect": post_peer["aspect"],
                "destination_hash": post_peer["destination_hash"],
                "epoch_s": round(post_epoch, 6),
                "monotonic_s": round(post_sent_mono, 6),
                "offset_s": round(post_sent_mono - window_start_mono, 6),
                "sent": post_sent,
                "packet_hash": post_hash,
                "issue": post_issue,
            }
        )
        time.sleep(0.05)

    clients_after = server.clients
    tx_bytes_after = server.txb
    announce_txc_after = rns.Transport.announce_txc
    verification = build_verification(
        arm=args.arm,
        duration_s=args.duration,
        rate_per_s=args.rate,
        burst_size=args.burst_size,
        burst_interval_s=args.burst_interval,
        seed=args.seed,
        peer_count=args.peers,
        peers=peers,
        specs=specs,
        schedule=schedule,
        expected_fixture_digest=expected_fixture_digest,
        expected_schedule_digest=expected_schedule_digest,
        server_online=server_online,
        required_clients=args.require_clients,
        clients_before=clients_before,
        clients_after=clients_after,
        events_sent=events_sent,
        controls=controls,
        tx_bytes_before=tx_bytes_before,
        tx_bytes_after=tx_bytes_after,
        announce_txc_before=announce_txc_before,
        announce_txc_after=announce_txc_after,
    )
    public_peers = public_peer_descriptors(peers)
    manifest = {
        "meta": {
            "generated_at_utc": datetime.now(timezone.utc).isoformat(),
            "seed": args.seed,
            "arm": args.arm,
            "duration_s": args.duration,
            "rate_per_s": args.rate,
            "burst_size": args.burst_size,
            "burst_interval_s": args.burst_interval,
            "peer_count": args.peers,
            "listen_ip": args.listen_ip,
            "listen_port": args.listen_port,
            "server_interface_name": SERVER_NAME,
            "pre_control_lead_s": args.pre_control_lead,
            "post_control_at_window_end": True,
            "require_clients": args.require_clients,
            "client_wait_s": args.client_wait_s,
            "config_dir": str(config_dir) if not cleanup_config else None,
            "config_dir_removed_after_run": cleanup_config,
            "window_start_monotonic_s": (
                round(window_start_mono, 6) if window_start_mono is not None else None
            ),
            "window_start_epoch_s": (
                round(window_start_epoch, 6) if window_start_epoch is not None else None
            ),
            "window_end_epoch_s": (
                round(window_end_epoch, 6) if window_end_epoch is not None else None
            ),
            "environment": env,
        },
        "fixture": {
            "peer_count": len(public_peers),
            "required_aspects": list(REQUIRED_ASPECTS),
            "aspects": {
                aspect: sum(
                    1 for peer in public_peers if peer["aspect"] == aspect
                )
                for aspect in REQUIRED_ASPECTS
            },
            "spec_digest": fixture_spec_digest(specs),
            "fixture_digest": fixture_digest(peers),
            "peers": public_peers,
            "synthetic_key_note": (
                "Seed-derived synthetic identities; never use for real peer "
                "authentication, messaging or production configuration."
            ),
        },
        "schedule": {
            "event_count": len(schedule),
            "schedule_digest": schedule_digest(schedule),
            "aspect_counts": schedule_aspect_counts(schedule),
            "events": schedule,
        },
        "controls": controls,
        "events_sent": events_sent,
        "verification": verification,
    }

    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")

    print(
        "[private-workload] arm={arm} seed={seed} peers={peers} "
        "events={events} controls={controls} clients={clients} "
        "tx_bytes_delta={tx} verified={verified}".format(
            arm=args.arm,
            seed=args.seed,
            peers=args.peers,
            events=verification["events_sent"],
            controls=verification["control_events_sent"],
            clients=clients_after,
            tx=verification["tx_bytes_delta"],
            verified=verification["verified"],
        )
    )
    if not verification["verified"]:
        print(
            "[private-workload] verification failed: {issues}".format(
                issues="; ".join(verification["issues"])
            ),
            file=sys.stderr,
        )
    if window_start_epoch is not None and window_end_epoch is not None:
        print(
            "window_start_epoch={start} window_end_epoch={end} "
            "listen={ip}:{port}".format(
                start=f"{window_start_epoch:.6f}",
                end=f"{window_end_epoch:.6f}",
                ip=args.listen_ip,
                port=args.listen_port,
            )
        )
    if args.out:
        print(f"JSON: {args.out}")

    try:
        rns.Reticulum.exit_handler()
    except Exception:  # noqa: BLE001 - teardown is best-effort after output
        pass
    if cleanup_config:
        shutil.rmtree(config_dir, ignore_errors=True)
    return 0 if verification["verified"] else 1


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--seed", type=int, default=20261221)
    parser.add_argument(
        "--arm", choices=("quiet", "steady", "bursty"), default="steady"
    )
    parser.add_argument("--duration", type=float, default=120.0)
    parser.add_argument("--rate", type=float, default=RATE_PER_S)
    parser.add_argument("--burst-size", type=int, default=BURST_SIZE)
    parser.add_argument("--burst-interval", type=float, default=BURST_INTERVAL_S)
    parser.add_argument("--peers", type=int, default=DEFAULT_PEER_COUNT)
    parser.add_argument("--listen-ip", default="127.0.0.1")
    parser.add_argument("--listen-port", type=int, default=DEFAULT_PORT)
    parser.add_argument("--config-dir", type=Path)
    parser.add_argument(
        "--keep-config",
        action="store_true",
        help="keep the temporary Reticulum config directory (if --config-dir was not given)",
    )
    parser.add_argument(
        "--require-clients",
        type=int,
        default=1,
        help="minimum connected private TCP clients required before measuring",
    )
    parser.add_argument("--client-wait-s", type=float, default=30.0)
    parser.add_argument("--pre-control-lead", type=float, default=2.0)
    parser.add_argument("--out", type=Path)
    args = parser.parse_args()

    if args.duration <= 0:
        parser.error("--duration must be positive")
    if args.rate <= 0 and args.arm != "quiet":
        parser.error("--rate must be positive for steady/bursty arms")
    if args.burst_size <= 0 or args.burst_interval <= 0:
        parser.error("--burst-size and --burst-interval must be positive")
    if args.peers <= 0:
        parser.error("--peers must be positive")
    if args.require_clients < 0:
        parser.error("--require-clients must be non-negative")
    if args.client_wait_s < 0:
        parser.error("--client-wait-s must be non-negative")
    if args.pre_control_lead < 0:
        parser.error("--pre-control-lead must be non-negative")
    if not 0 <= args.listen_port <= 65535:
        parser.error("--listen-port must be in 0..65535")
    if args.arm == "bursty":
        try:
            build_schedule(
                args.arm, args.duration, args.rate, args.burst_size, args.burst_interval
            )
        except ValueError as error:
            parser.error(str(error))
    try:
        return run_generator(args)
    except RuntimeError as error:
        print(f"[private-workload] {error}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
