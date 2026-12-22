"""Synchronized USB lab run on a dedicated install. Never configure the phone."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import json
from pathlib import Path
import tempfile
import time

import device_collect as dc
import private_workload as workload
import thread_cpu

PACKAGE = "network.columba.app.cpulab.debug"
ARMS = ("quiet", "steady", "bursty")


def schedule(arm, seconds, peers):
    # Reserve 2s before and 4s after the traffic for snapshot skew and queue drain.
    events = workload.build_schedule(arm, seconds, peers=peers)
    for event in events:
        event["offset_s"] = 2 + event["offset_s"] * (seconds - 6) / seconds
    return events


def pause_until(target):
    time.sleep(max(0, target - time.monotonic()))


def display(adb):
    return dc._shell_match(adb.shell("dumpsys power"), r"mWakefulness=(\w+)")


def emit(events, send, t0):
    offsets = []
    for event in events:
        pause_until(t0 + event["offset_s"])
        offsets.append(time.monotonic() - t0)
        send(event["peer_index"])
    return offsets


def trace(adb, server, send, peers, arm, duration):
    """One separate thread pass. Keep the process experiment free of thread sweeps."""
    dc.check_target(adb)
    uid = dc.read_app_uid(adb)
    screen = display(adb)
    if screen not in ("Dozing", "Asleep") or server.clients != 1:
        raise RuntimeError("Expected sleeping display and a single private client")
    events = schedule(arm, duration, peers)
    with ThreadPoolExecutor(max_workers=1) as pool:
        future = pool.submit(emit, events, send, time.monotonic())
        run = thread_cpu.collect_thread_run(adb, PACKAGE, duration, 1.0)
        offsets = future.result()
    logs = dc.collect_log_window(adb, uid, run["start"]["epoch_s"], run["end"]["epoch_s"])
    lag = max((abs(t - e["offset_s"]) for e, t in zip(events, offsets)), default=0)
    run.update(arm=arm, logs=logs, scheduled=len(events), max_generator_lag_s=lag,
               workload_verified=(logs["coverage"]["covered"] and lag <= 0.25
                                  and logs["counts"].get("incoming_processing") == len(events)
                                  and server.clients == 1 and display(adb) == screen))
    return run


def measure(adb, server, send, peers, arm, duration, repeat):
    events = schedule(arm, duration, peers)
    dc.check_target(adb)
    initial_display = display(adb)
    if server.clients != 1 or initial_display not in ("Dozing", "Asleep"):
        raise RuntimeError("Expected a single private TCP client and sleeping display")
    before = server.txb
    t0 = time.monotonic()
    start = dc.collect_snapshot(adb)
    offsets = emit(events, send, t0)
    pause_until(t0 + duration)
    end = dc.collect_snapshot(adb)
    screen = display(adb)
    sent_bytes = server.txb - before
    clients = server.clients
    logs = dc.collect_log_window(adb, start["uid"], start["epoch_s"], end["epoch_s"])
    interval = dc.compute_interval(start, end, logs)
    interval["snapshot_skew_s"] = max(start["snapshot_skew_s"], end["snapshot_skew_s"])
    dc.check_window(interval, duration)
    issues = []
    if screen != initial_display:
        issues.append("display_changed")
    if clients != 1 or (events and sent_bytes <= 0):
        issues.append("client_or_tx_missing")
    if logs["counts"].get("incoming_processing") != len(events):
        issues.append("receipt_count_differs")
    if max((abs(t - e["offset_s"]) for e, t in zip(events, offsets)), default=0) > 0.25:
        issues.append("late_generator")
    return dict(arm=arm, repeat=repeat, start=start, end=end, logs=logs, interval=interval,
                requested_duration_s=duration, tx_bytes=sent_bytes, scheduled=len(events),
                schedule_digest=workload.schedule_digest(events), actual_offsets_s=offsets,
                display_start=initial_display, display_end=screen, comparison_issues=issues)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--duration", type=int, default=120)
    parser.add_argument("--repeats", type=int, default=3)
    parser.add_argument("--thread-pass", choices=ARMS, help="one separate sampled run instead of the matrix")
    args = parser.parse_args()
    if args.duration < 20 or args.repeats < 1:
        parser.error("Use at least 20 seconds and one repeat")
    adb = dc.AdbClient(package=PACKAGE)
    dc.check_target(adb)
    args.out.mkdir(parents=True, exist_ok=False)
    rns, lxmf = workload._load_rns()
    versions = workload.verify_environment(rns, lxmf)
    with tempfile.TemporaryDirectory() as tmp:
        workload.write_rns_config(Path(tmp), "127.0.0.1", workload.DEFAULT_PORT)
        rns.Reticulum(configdir=tmp, loglevel=2)
        # Same synthetic host policy as private_workload. Phone settings stay unchanged.
        rns.Transport.STAMP_DESTINATIONS = False
        rns.Transport.STAMP_PRS = False
        rns.Transport.STAMP_LRS = False
        server = workload.find_server(rns)
        peers = workload.build_rns_fixture(rns, lxmf, 20261221, 48)
        if not server or not workload.wait_for_clients(server, 1, 100)[1]:
            raise RuntimeError("No lab client")
        def send(index):
            peer = peers[index]
            data = workload.app_data_for_peer(peer, int(time.time()), rns, lxmf)
            ok, reason, _ = workload.send_announce(peer, data, rns, lxmf)
            if not ok:
                raise RuntimeError(reason)

        meta = dict(device=dc.collect_metadata(adb), versions=versions,
                    fixture=workload.fixture_digest(peers), seed=20261221)
        if meta["device"]["configured_interface_types"] != ["TCPClientInterface"]:
            raise RuntimeError("Verify that only the lab TCP client is configured")
        (args.out / "metadata.json").write_text(json.dumps(meta, indent=2))
        print("Warming private connection", flush=True)
        for i in range(len(peers)):
            send(i)
            time.sleep(0.8)
        time.sleep(8)
        if args.thread_pass:
            run = trace(adb, server, send, peers, args.thread_pass, args.duration)
            (args.out / "threads.json").write_text(json.dumps(run, indent=2))
            print("Workload verified:", run["workload_verified"], run["attribution"]["status"])
            return 0 if run["workload_verified"] and run["attribution"]["valid"] else 1
        valid = True
        for i in range(args.repeats):
            for arm in ARMS[i % 3:] + ARMS[:i % 3]:
                print("Starting", i + 1, arm, flush=True)
                row = measure(adb, server, send, peers, arm, args.duration, i + 1)
                valid &= row["interval"]["valid"] and not row["comparison_issues"]
                path = args.out / f"{i+1}-{arm}.json"
                path.write_text(json.dumps(row, indent=2))
                print(path.name, row["interval"]["status"], row["comparison_issues"],
                      row["logs"]["counts"].get("incoming_processing"), flush=True)
        return 0 if valid else 1


if __name__ == "__main__":
    raise SystemExit(main())
