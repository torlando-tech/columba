"""Host-side generator process for one plan-18 arm.

Runs one private RNS instance with a single TCPServerInterface on a dedicated
port, builds the phase-10 48-peer synthetic fixture from the logged seed, and
serves one connected lab client. The runner (variant_matrix.py) spawns one
worker per interleaved arm and drives it over stdin:

    GO <mode> <duration>      -> paced schedule sends; reply line (JSON)
                                 {"ok": true, "offsets_s": [...], "tx_bytes": d,
                                  "clients": n, "scheduled": n,
                                  "expected_distinct": n}
    TXB                       -> {"tx_bytes": total, "clients": n}
    DROP                      -> close the accepted client socket (refusal)
    QUIT                      -> exit

Modes are the phase-10 quiet/steady/bursty schedules; for refusal windows the
runner removes the adb reverse mapping and then sends DROP, so the app sees
EOF and reconnects against a refused port. Announce payloads are synthetic;
no received peer data, private material or production code is used, and the
worker never logs peer content.
"""
from __future__ import annotations

import argparse
import json
import socket
import sys
import time
from pathlib import Path

import private_workload as workload


def emit(events, send, t0):
    offsets = []
    for event in events:
        time.sleep(max(0.0, t0 + event["offset_s"] - time.monotonic()))
        offsets.append(time.monotonic() - t0)
        send(event["peer_index"])
    return offsets


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, required=True)
    parser.add_argument("--seed", type=int, default=20261221)
    parser.add_argument("--peers", type=int, default=48)
    parser.add_argument("--configdir", type=Path, required=True)
    parser.add_argument("--warmup-gap", type=float, default=0.8)
    args = parser.parse_args()

    rns, lxmf = workload._load_rns()
    versions = workload.verify_environment(rns, lxmf)
    workload.write_rns_config(args.configdir, "127.0.0.1", args.port)
    rns.Reticulum(configdir=str(args.configdir), loglevel=2)
    rns.Transport.STAMP_DESTINATIONS = False
    rns.Transport.STAMP_PRS = False
    rns.Transport.STAMP_LRS = False
    server = workload.find_server(rns)
    if server is None:
        print(json.dumps({"ready": False, "error": "no server"}), flush=True)
        return 1
    peers = workload.build_rns_fixture(rns, lxmf, args.seed, args.peers)

    def send(index: int) -> None:
        peer = peers[index]
        data = workload.app_data_for_peer(peer, int(time.time()), rns, lxmf)
        ok, reason, _ = workload.send_announce(peer, data, rns, lxmf)
        if not ok:
            raise RuntimeError(reason)

    if not workload.wait_for_clients(server, 1, 100)[1]:
        print(json.dumps({"ready": False, "error": "no client"}), flush=True)
        return 1

    print(json.dumps({
        "ready": True, "peers": args.peers, "seed": args.seed,
        "fixture": workload.fixture_digest(peers), "versions": versions,
    }), flush=True)

    # Warmup: admit every fixture peer once so all windows start from the same
    # ledger state, then settle like the phase-10 runner.
    for i in range(args.peers):
        send(i)
        time.sleep(args.warmup_gap)
    time.sleep(8)
    print(json.dumps({"warmed": True, "tx_bytes": server.txb, "clients": server.clients}),
          flush=True)

    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        if line == "QUIT":
            return 0
        if line == "TXB":
            print(json.dumps({"tx_bytes": server.txb, "clients": server.clients}), flush=True)
            continue
        if line == "DROP":
            # Refusal workload: cut the established connection server-side so
            # the app sees EOF and starts reconnecting against a refused port
            # (the runner removed the adb reverse first). The listener stays
            # open so the app reconnects once the runner re-adds the reverse.
            dropped = 0
            for spawned in list(server.spawned_interfaces):
                try:
                    spawned.socket.shutdown(socket.SHUT_RDWR)
                    dropped += 1
                except Exception:
                    pass
            print(json.dumps({"ok": True, "dropped": dropped}), flush=True)
            continue
        parts = line.split()
        if parts[0] != "GO" or len(parts) != 3:
            print(json.dumps({"ok": False, "error": "bad command"}), flush=True)
            continue
        mode, duration = parts[1], int(parts[2])
        if mode not in ("quiet", "steady", "bursty"):
            print(json.dumps({"ok": False, "error": f"bad mode {mode}"}), flush=True)
            continue
        events = workload.build_schedule(mode, duration, peers=peers)
        for event in events:
            event["offset_s"] = 2 + event["offset_s"] * (duration - 6) / duration
        before = server.txb
        t0 = time.monotonic()
        offsets = emit(events, send, t0)
        lag = max((abs(t - e["offset_s"]) for e, t in zip(events, offsets)), default=0.0)
        print(json.dumps({
            "ok": True, "offsets_s": offsets, "tx_bytes": server.txb - before,
            "clients": server.clients, "scheduled": len(events),
            # Unique fixture destinations announced in this window: event
            # coverage independent of how many log lines each event emits.
            "expected_distinct": len({event["peer_index"] for event in events}),
            "max_generator_lag_s": lag,
            "schedule_digest": workload.schedule_digest(events),
        }), flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
