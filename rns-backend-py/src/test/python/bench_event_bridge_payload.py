#!/usr/bin/env python3
"""Host diagnostic harness for the announce payload conversion path.

The direct arm receives the current private bridge payload of Python bytes.
The legacy arm simulates the removed contract on the same worker/callback
thread: Python hex-encodes each of the five binary fields and the Kotlin-side
consumer hex-decodes them again. The harness reports host Python worker CPU,
callback latency, queue pressure, drops, conversions and tracemalloc peak.

It is synthetic and host-only: it does not claim Android/Chaquopy JNI timing.
The Android cross-boundary behavior is covered by
``PythonEventBridgeHexBoundaryInstrumentedTest``.
"""
from __future__ import annotations

import importlib.util
import json
import statistics
import sys
import time
import tracemalloc
import types
from collections import deque
from pathlib import Path

EVENT_BRIDGE_PATH = Path(__file__).resolve().parents[2] / "main/python/event_bridge.py"
BINARY_FIELDS = (
    "destination_hash",
    "identity_hash",
    "public_key",
    "app_data",
    "announce_packet_hash",
)
WORKLOADS = (
    ("quiet", 4, 0.25),
    ("representative", 12, 0.08),
    ("burst", 200, 0.0),
)


class SyntheticIdentity:
    def __init__(self, index: int):
        self.hash = bytes((index + byte) % 256 for byte in range(32))
        self._public_key = bytes((index + byte * 7) % 256 for byte in range(64))

    def get_public_key(self):
        return self._public_key


def load_event_bridge():
    rns = types.ModuleType("RNS")
    setattr(rns, "LOG_DEBUG", 1)
    setattr(rns, "LOG_ERROR", 3)
    setattr(rns, "log", lambda message, *args: None)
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

    spec = importlib.util.spec_from_file_location("event_bridge_bench", EVENT_BRIDGE_PATH)
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def sequence(index: int):
    destination = bytes((index * 5 + byte) % 256 for byte in range(32))
    app_data = bytes((index * 11 + byte) % 256 for byte in range(16))
    packet_hash = bytes((index * 13 + byte) % 256 for byte in range(32))
    return destination, SyntheticIdentity(index), app_data, packet_hash


def make_callback(arm: str, fifo: deque):
    state = {
        "accepted": 0,
        "latencies": [],
        "drops": 0,
        "conversions": 0,
        "checksum": 0,
    }

    def on_event(payload):
        started = time.perf_counter_ns()
        enqueued = fifo.popleft()
        latency_ms = (started - enqueued) / 1_000_000.0
        state["latencies"].append(latency_ms)
        state["accepted"] += 1

        checksum = 0
        for field in BINARY_FIELDS:
            value = payload[field]
            if arm == "legacy":
                encoded = None if value is None else bytes(value).hex()
                decoded = None if encoded is None else bytes.fromhex(encoded)
                state["conversions"] += (0 if value is None else 2)
            else:
                decoded = value
                state["conversions"] += 1
            if decoded is not None:
                checksum += sum(decoded)
        state["checksum"] ^= checksum

    return types.SimpleNamespace(onEvent=on_event), state


def run_arm(module, arm: str, workload, count: int, interval: float):
    module._reset_announce_dispatch()
    # Handlers capture the generation at creation, so create one after the
    # per-arm reset rather than reusing a handler from an earlier generation.
    handler = module._AnnounceHandler("lxmf.delivery")
    module._announce_dropped = 0
    module._announce_queue.maxsize = 1024
    fifo: deque = deque()
    callback, state = make_callback(arm, fifo)
    setattr(module, "_on_announce", callback)

    warmup = sequence(1000)
    for _ in range(3):
        fifo.append(time.perf_counter_ns())
        handler.received_announce(warmup[0], warmup[1], warmup[2], warmup[3], False)
    assert module._flush_announce_queue(5.0), f"{arm} warmup did not drain"
    state["accepted"] = 0
    state["latencies"] = []
    state["conversions"] = 0

    tracemalloc.start()
    cpu_start = time.process_time()
    wall_start = time.perf_counter()
    max_depth = 0
    for index in range(count):
        destination, identity, app_data, packet_hash = sequence(index)
        fifo.append(time.perf_counter_ns())
        handler.received_announce(destination, identity, app_data, packet_hash, index % 2 == 1)
        max_depth = max(max_depth, module._announce_queue.qsize())
        if interval:
            time.sleep(interval)
    assert module._flush_announce_queue(5.0), f"{arm} {workload} did not drain"
    wall_s = time.perf_counter() - wall_start
    cpu_ms = (time.process_time() - cpu_start) * 1000.0
    _, peak_bytes = tracemalloc.get_traced_memory()
    tracemalloc.stop()

    latencies = state["latencies"]
    ordered = sorted(latencies)
    p95 = ordered[int((len(ordered) - 1) * 0.95)]
    return {
        "arm": arm,
        "workload": workload,
        "count": count,
        "rate_per_s": round(count / wall_s, 1),
        "accepted": state["accepted"],
        "drops": module._announce_dropped,
        "max_queue_depth": max_depth,
        "process_cpu_ms_per_event": round(cpu_ms / count, 3),
        "conversions_per_event": round(state["conversions"] / count, 1),
        "median_latency_ms": round(statistics.median(latencies), 3),
        "p95_latency_ms": round(p95, 3),
        "tracemalloc_peak_kib_per_event": round(peak_bytes / 1024.0 / count, 3),
        "checksum": state["checksum"],
    }


def main() -> int:
    startup_start = time.perf_counter()
    module = load_event_bridge()
    startup_ms = (time.perf_counter() - startup_start) * 1000.0

    rows = []
    for workload, count, interval in WORKLOADS:
        for arm in ("legacy", "direct"):
            rows.append(run_arm(module, arm, workload, count, interval))

    print(f"startup_module_load_ms={startup_ms:.1f}")
    print(
        json.dumps(
            {
                "host_python_synthetic": True,
                "fields": list(BINARY_FIELDS),
                "rows": rows,
            },
            separators=(",", ":"),
        )
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
