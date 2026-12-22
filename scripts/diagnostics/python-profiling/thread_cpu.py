#!/usr/bin/env python3
"""Separate read-only per-thread CPU sampling pass for Columba processes.

Reads /proc/<pid>/task/*/stat at the measured window boundaries and at a
periodic sampling interval, compares covered thread deltas with process CPU
from /proc/<pid>/stat, and labels short-lived or unpaired threads as missing
coverage. Thread totals are reported separately and are never added to process
CPU.

This pass is intentionally separate from the boundary-snapshot collector because
thread sweeps add per-sample overhead and only observe threads alive at sample
points. It samples CPU counters; short-lived threads between samples and
run-queue/wakeup attribution require a scheduler trace (not implemented here).
No peer names, addresses, keys, messages, or raw log lines are exported.
"""
from __future__ import annotations

import argparse
import csv
import json
import math
import platform
import sys
import time
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

sys.dont_write_bytecode = True

SCRIPT_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPT_DIR))

from cpu_metrics import parse_proc_stat  # noqa: E402
import device_collect as dc  # noqa: E402

SAMPLE_INTERVAL_S = 1.0
ROLES = ("app", "service")


def parse_thread_stats(text: str) -> dict[str, Any]:
    """Parse concatenated /proc/<pid>/task/<tid>/stat lines into a tid map."""
    threads: dict[int, dict[str, Any]] = {}
    issues: list[str] = []
    malformed = 0
    for raw in text.splitlines():
        line = raw.strip()
        if not line:
            continue
        try:
            stat = parse_proc_stat(line)
        except ValueError:
            malformed += 1
            continue
        tid = int(stat["pid"])
        if tid in threads:
            issues.append(f"duplicate_tid:{tid}")
        user = int(stat["utime_ticks"])
        system = int(stat["stime_ticks"])
        threads[tid] = {
            "tid": tid,
            "name": stat["comm"],
            "state": stat.get("state"),
            "user_ticks": user,
            "system_ticks": system,
            "ticks": user + system,
        }
    return {
        "threads": threads,
        "malformed_lines": malformed,
        "line_count": len(threads) + malformed,
        "issues": issues,
    }


def _ticks_from_entry(entry: dict[str, Any]) -> int | None:
    value = entry.get("ticks")
    if value is not None:
        return int(value)
    user = entry.get("user_ticks", entry.get("user"))
    system = entry.get("system_ticks", entry.get("system"))
    if user is None or system is None:
        return None
    return int(user) + int(system)


def _threads_map(value: Any) -> dict[int, dict[str, Any]] | None:
    if not isinstance(value, dict):
        return None
    normalized: dict[int, dict[str, Any]] = {}
    for key, entry in value.items():
        if not isinstance(entry, dict):
            continue
        tid = int(entry.get("tid", key))
        ticks = _ticks_from_entry(entry)
        normalized[tid] = {
            "tid": tid,
            "name": entry.get("name", entry.get("comm")),
            "state": entry.get("state"),
            "ticks": ticks,
        }
    return normalized


def _process_ticks(role: dict[str, Any]) -> int | None:
    value = role.get("process_ticks")
    if isinstance(value, dict):
        ticks = value.get("ticks")
        if ticks is not None:
            return int(ticks)
        user = value.get("user")
        system = value.get("system")
        if user is not None and system is not None:
            return int(user) + int(system)
    stat = role.get("stat_ticks")
    if isinstance(stat, dict):
        if stat.get("ticks") is not None:
            return int(stat["ticks"])
        if stat.get("user") is not None and stat.get("system") is not None:
            return int(stat["user"]) + int(stat["system"])
    return None


def _process_cpu_s(ticks: int | None, clk_tck: int) -> float | None:
    if ticks is None or clk_tck <= 0:
        return None
    return ticks / clk_tck


def _role_for_sample(snapshot: dict[str, Any], role: str) -> dict[str, Any] | None:
    roles = snapshot.get("roles") if isinstance(snapshot.get("roles"), dict) else {}
    item = roles.get(role)
    return item if isinstance(item, dict) else None


def compute_thread_attribution(
    start: dict[str, Any],
    end: dict[str, Any],
    samples: list[dict[str, Any]] | None = None,
) -> dict[str, Any]:
    """Compute per-role thread deltas and process-coverage gaps from snapshots."""
    samples = list(samples or [])
    observations = [start] + samples + [end]
    start_uptime = start.get("uptime_s")
    end_uptime = end.get("uptime_s")
    elapsed_s: float | None = None
    if start_uptime is not None and end_uptime is not None:
        delta = float(end_uptime) - float(start_uptime)
        if math.isfinite(delta) and delta > 0:
            elapsed_s = delta
    clk_tck = end.get("clk_tck") or start.get("clk_tck")
    result: dict[str, Any] = {
        "valid": False,
        "status": "ok",
        "issues": [],
        "elapsed_s": elapsed_s,
        "clk_tck": clk_tck if isinstance(clk_tck, int) and clk_tck > 0 else None,
        "sample_count": len(samples),
        "roles": {},
        "validity": {"process_cpu": False, "thread_coverage": False},
        "note": (
            "per-thread CPU is reported separately; it is never added to process "
            "CPU. Missing coverage and sampling gaps invalidate thread attribution."
        ),
    }
    if elapsed_s is None:
        result["status"] = "empty_interval"
        result["issues"].append("non_positive_elapsed")
        return result
    if not isinstance(clk_tck, int) or clk_tck <= 0:
        result["status"] = "incomplete"
        result["issues"].append("missing_clk_tck")
        return result

    process_valid_all = True
    coverage_valid_all = True
    for role in ROLES:
        role_out = _compute_role(
            role,
            observations,
            clk_tck,
            start_uptime,
            end_uptime,
        )
        result["roles"][role] = role_out
        result["issues"].extend(f"{role}:{issue}" for issue in role_out["issues"])
        process_valid_all = process_valid_all and bool(role_out["process_cpu_valid"])
        coverage_valid_all = coverage_valid_all and bool(
            role_out["thread_coverage_valid"]
        )

    result["validity"] = {
        "process_cpu": process_valid_all,
        "thread_coverage": coverage_valid_all,
    }
    if not process_valid_all:
        result["status"] = "process_cpu_invalid"
    elif not coverage_valid_all:
        result["status"] = "thread_coverage_invalid"
    result["valid"] = process_valid_all and coverage_valid_all
    if not coverage_valid_all:
        result["missing_coverage"] = [
            issue
            for role_out in result["roles"].values()
            for issue in role_out["missing_coverage_issues"]
        ]
    else:
        result["missing_coverage"] = []
    return result


def _compute_role(
    role: str,
    observations: list[dict[str, Any]],
    clk_tck: int,
    start_uptime: float | None,
    end_uptime: float | None,
) -> dict[str, Any]:
    output: dict[str, Any] = {
        "status": "ok",
        "pid_start": None,
        "pid_end": None,
        "process_ticks_delta": None,
        "process_cpu_s": None,
        "process_cpu_valid": False,
        "thread_complete_ticks": 0,
        "thread_complete_cpu_s": None,
        "thread_partial_observed_ticks": 0,
        "thread_partial_observed_cpu_s": None,
        "unattributed_ticks": None,
        "unattributed_cpu_s": None,
        "thread_coverage_ratio": None,
        "thread_coverage_valid": False,
        "complete_thread_count": 0,
        "partial_thread_count": 0,
        "missing_coverage_issues": [],
        "issues": [],
        "threads": [],
    }
    start_role = _role_for_sample(observations[0], role)
    end_role = _role_for_sample(observations[-1], role)
    if not start_role or not end_role:
        output["status"] = "missing"
        output["issues"].append("missing_process_snapshot")
        output["missing_coverage_issues"].append("missing_process_snapshot")
        return output

    start_pid = start_role.get("pid")
    end_pid = end_role.get("pid")
    output["pid_start"] = start_pid
    output["pid_end"] = end_pid
    if start_pid is None or end_pid is None:
        output["status"] = "missing"
        output["issues"].append("missing_pid")
        output["missing_coverage_issues"].append("missing_pid")
        return output
    if start_pid != end_pid:
        output["status"] = "pid_reset"
        output["issues"].append("pid_changed")
        output["missing_coverage_issues"].append("pid_changed")
        return output

    start_ticks = _process_ticks(start_role)
    end_ticks = _process_ticks(end_role)
    if start_ticks is None or end_ticks is None:
        output["status"] = "missing"
        output["issues"].append("missing_process_ticks")
        output["missing_coverage_issues"].append("missing_process_ticks")
    else:
        process_delta = end_ticks - start_ticks
        if process_delta < 0:
            output["status"] = "counter_reset"
            output["issues"].append("process_cpu_reset")
            output["missing_coverage_issues"].append("process_cpu_reset")
        else:
            output["process_ticks_delta"] = process_delta
            output["process_cpu_s"] = _process_cpu_s(process_delta, clk_tck)
            output["process_cpu_valid"] = True

    start_threads = _threads_map(start_role.get("threads"))
    end_threads = _threads_map(end_role.get("threads"))
    sample_tables: list[dict[int, dict[str, Any]] | None] = []
    sample_pids: list[Any] = []
    table_issues: list[str] = []
    for sample_index, snapshot in enumerate(observations[1:-1], start=1):
        sample_role = _role_for_sample(snapshot, role)
        if not sample_role:
            sample_tables.append(None)
            sample_pids.append(None)
            table_issues.append(f"sample:{sample_index}:missing_role")
            continue
        sample_pids.append(sample_role.get("pid"))
        if sample_role.get("pid") != start_pid:
            table_issues.append(f"sample:{sample_index}:pid_changed")
        table = _threads_map(sample_role.get("threads"))
        sample_tables.append(table)
        if table is None:
            table_issues.extend(
                f"sample:{sample_index}:{issue}"
                for issue in sample_role.get("thread_issues", [])
            )
            if not sample_role.get("thread_issues"):
                table_issues.append(f"sample:{sample_index}:missing_thread_table")

    boundary_table_ok = start_threads is not None and end_threads is not None
    if start_threads is None:
        table_issues.append("start:missing_thread_table")
    if end_threads is None:
        table_issues.append("end:missing_thread_table")
    if start_role.get("thread_issues"):
        table_issues.extend(f"start:{issue}" for issue in start_role.get("thread_issues", []))
    if end_role.get("thread_issues"):
        table_issues.extend(f"end:{issue}" for issue in end_role.get("thread_issues", []))
    output["issues"].extend(table_issues)
    if not boundary_table_ok:
        output["missing_coverage_issues"].extend(table_issues)

    if not boundary_table_ok:
        output["thread_coverage_valid"] = False
        available: dict[int, dict[str, Any]] = {}
        for table in [start_threads, end_threads, *sample_tables]:
            if table:
                for tid, entry in table.items():
                    available.setdefault(tid, entry)
        output["threads"] = [
            {
                "tid": tid,
                "name": entry.get("name"),
                "last_state": entry.get("state"),
                "coverage": "missing_boundary_thread_table",
                "coverage_complete": False,
                "in_complete_thread_sum": False,
                "first_seen_sample": None,
                "last_seen_sample": None,
                "ticks": None,
                "cpu_s": None,
                "issue": "missing_boundary_thread_table",
            }
            for tid, entry in sorted(available.items())
        ]
        if output["process_ticks_delta"] is not None:
            output["unattributed_ticks"] = output["process_ticks_delta"]
            output["unattributed_cpu_s"] = (
                output["unattributed_ticks"] / clk_tck
                if output["unattributed_ticks"] is not None
                else None
            )
        output["thread_complete_cpu_s"] = 0.0
        output["thread_partial_observed_cpu_s"] = 0.0
        output["status"] = "partial" if output["status"] == "ok" else output["status"]
        return output

    table_by_index: list[dict[int, dict[str, Any]] | None] = (
        [start_threads] + sample_tables + [end_threads]
    )
    all_tids = sorted(
        {
            tid
            for table in table_by_index
            if table is not None
            for tid in table
        }
    )
    complete_ticks_sum = 0
    partial_ticks_sum = 0
    complete_thread_count = 0
    partial_thread_count = 0
    thread_issues: list[str] = []
    rows: list[dict[str, Any]] = []

    for tid in all_tids:
        observations_for_tid: list[tuple[int, dict[str, Any] | None]] = []
        for sample_index, table in enumerate(table_by_index):
            if table is None:
                observations_for_tid.append((sample_index, None))
            else:
                observations_for_tid.append((sample_index, table.get(tid)))
        seen = [
            (sample_index, entry)
            for sample_index, entry in observations_for_tid
            if entry is not None
        ]
        if not seen:
            continue
        first_index, first_entry = seen[0]
        last_index, last_entry = seen[-1]
        ticks_series = [entry.get("ticks") for _, entry in seen]
        available_ticks = [int(value) for value in ticks_series if value is not None]
        tick_reset = any(
            later < earlier
            for earlier, later in zip(available_ticks, available_ticks[1:])
        )
        missing_middle_table = any(table_by_index[index] is None for index in range(first_index, last_index + 1))
        present_at_start = tid in start_threads
        present_at_end = tid in end_threads
        every_index_present = all(
            entry is not None for _, entry in observations_for_tid
        )
        continuous_from_first_to_last = all(
            (table_by_index[index] is not None and tid in table_by_index[index])
            for index in range(first_index, last_index + 1)
        )
        coverage = "paired"
        coverage_complete = False
        reported_ticks: int | None = None
        issue: str | None = None

        if tick_reset:
            coverage = "thread_tick_reset"
            issue = f"thread_tick_reset:{tid}"
        elif present_at_start and present_at_end:
            start_ticks_for_tid = start_threads[tid].get("ticks")
            end_ticks_for_tid = end_threads[tid].get("ticks")
            if start_ticks_for_tid is None or end_ticks_for_tid is None:
                coverage = "missing_thread_ticks"
                issue = f"missing_thread_ticks:{tid}"
            elif every_index_present and not missing_middle_table:
                reported_ticks = int(end_ticks_for_tid) - int(start_ticks_for_tid)
                coverage = "paired"
                coverage_complete = True
            else:
                first_ticks = first_entry.get("ticks")
                last_ticks = last_entry.get("ticks")
                if first_ticks is not None and last_ticks is not None and start_ticks_for_tid is not None:
                    reported_ticks = max(0, int(last_ticks) - int(first_ticks))
                coverage = "sampling_gap"
                issue = f"thread_sampling_gap:{tid}"
        elif present_at_start and not present_at_end:
            start_ticks_for_tid = start_threads[tid].get("ticks")
            last_ticks_for_tid = last_entry.get("ticks")
            if start_ticks_for_tid is None or last_ticks_for_tid is None:
                coverage = "missing_thread_ticks"
                issue = f"missing_thread_ticks:{tid}"
            else:
                reported_ticks = max(0, int(last_ticks_for_tid) - int(start_ticks_for_tid))
                coverage = "exited_before_end"
                issue = f"thread_exited_before_end:{tid}"
        elif not present_at_start and present_at_end:
            end_ticks_for_tid = end_threads[tid].get("ticks")
            if end_ticks_for_tid is None:
                coverage = "missing_thread_ticks"
                issue = f"missing_thread_ticks:{tid}"
            elif not continuous_from_first_to_last or missing_middle_table:
                reported_ticks = int(end_ticks_for_tid)
                coverage = "sampling_gap"
                issue = f"thread_sampling_gap:{tid}"
            else:
                # It did not exist at the start snapshot, so its cumulative CPU
                # at the end is entirely inside the measured window.
                reported_ticks = int(end_ticks_for_tid)
                coverage = "created_after_start"
                coverage_complete = True
        else:
            last_ticks_for_tid = last_entry.get("ticks")
            reported_ticks = int(last_ticks_for_tid) if last_ticks_for_tid is not None else None
            coverage = "created_and_exited"
            issue = f"thread_created_and_exited:{tid}"

        if ticks_series and any(value is None for value in ticks_series):
            if issue is None:
                issue = f"missing_thread_ticks:{tid}"
            coverage_complete = False

        cpu_s = (
            reported_ticks / clk_tck if reported_ticks is not None else None
        )
        if coverage_complete and reported_ticks is not None:
            complete_ticks_sum += reported_ticks
            complete_thread_count += 1
        elif reported_ticks is not None:
            partial_ticks_sum += reported_ticks
            partial_thread_count += 1
        if issue:
            thread_issues.append(issue)
        rows.append(
            {
                "tid": tid,
                "name": last_entry.get("name", first_entry.get("name")),
                "last_state": last_entry.get("state"),
                "coverage": coverage,
                "coverage_complete": coverage_complete,
                "in_complete_thread_sum": coverage_complete,
                "first_seen_sample": first_index,
                "last_seen_sample": last_index,
                "ticks": reported_ticks,
                "cpu_s": cpu_s,
                "issue": issue,
            }
        )

    rows.sort(key=lambda row: (-(row["ticks"] or 0), row["tid"]))
    output["threads"] = rows
    output["thread_complete_ticks"] = complete_ticks_sum
    output["thread_complete_cpu_s"] = complete_ticks_sum / clk_tck
    output["thread_partial_observed_ticks"] = partial_ticks_sum
    output["thread_partial_observed_cpu_s"] = partial_ticks_sum / clk_tck
    output["complete_thread_count"] = complete_thread_count
    output["partial_thread_count"] = partial_thread_count
    output["issues"].extend(thread_issues)
    output["missing_coverage_issues"].extend(thread_issues)
    if table_issues:
        output["missing_coverage_issues"].extend(table_issues)

    if output["process_ticks_delta"] is not None:
        unattributed = output["process_ticks_delta"] - complete_ticks_sum
        output["unattributed_ticks"] = unattributed
        output["unattributed_cpu_s"] = unattributed / clk_tck
        process_delta = output["process_ticks_delta"]
        if process_delta > 0:
            output["thread_coverage_ratio"] = complete_ticks_sum / process_delta
        tolerance = max(2, int(round(abs(process_delta) * 0.02)))
        mismatch = abs(unattributed) > tolerance
        if mismatch:
            issue = f"process_thread_mismatch:{unattributed}:tolerance={tolerance}"
            output["issues"].append(issue)
            output["missing_coverage_issues"].append(issue)
        clean_issues = (
            not table_issues
            and not thread_issues
            and not mismatch
            and output["process_cpu_valid"]
        )
        output["thread_coverage_valid"] = clean_issues
    else:
        output["thread_coverage_valid"] = False
    if output["issues"] and output["status"] == "ok":
        output["status"] = "partial"
    return output


def collect_thread_table(adb: Any, pid: int | None) -> tuple[dict[int, dict[str, Any]] | None, list[str]]:
    if pid is None:
        return None, ["missing_pid"]
    command = f'cat /proc/{pid}/task/*/stat'
    text = adb.allow(command, run_as=True, timeout=30.0)
    if text is None:
        return None, ["thread_stat_read_failed"]
    parsed = parse_thread_stats(text)
    issues = list(parsed["issues"])
    if parsed["malformed_lines"]:
        issues.append(f"thread_stat_malformed_lines:{parsed['malformed_lines']}")
    if not parsed["threads"]:
        issues.append("empty_thread_table")
    return parsed["threads"], issues


def _collect_roles(adb: Any, pids: dict[str, int | None], *, include_process: bool) -> dict[str, Any]:
    roles: dict[str, Any] = {}
    for role in ROLES:
        pid = pids.get(role)
        entry: dict[str, Any] = {
            "pid": pid,
            "status": "ok",
            "process_ticks": None,
            "threads": None,
            "thread_issues": [],
            "issues": [],
        }
        if pid is None:
            entry["status"] = "missing"
            entry["issues"].append("missing_pid")
            roles[role] = entry
            continue
        if include_process:
            stat_text = adb.allow(f"cat /proc/{pid}/stat", run_as=True, timeout=15.0)
            if stat_text is None:
                entry["issues"].append("proc_stat_read_failed")
            else:
                try:
                    stat = parse_proc_stat(stat_text)
                    entry["process_ticks"] = {
                        "user": stat["utime_ticks"],
                        "system": stat["stime_ticks"],
                    }
                except ValueError as error:
                    entry["issues"].append(f"proc_stat_parse_failed:{error}")
        threads, thread_issues = collect_thread_table(adb, pid)
        entry["threads"] = threads
        entry["thread_issues"] = thread_issues
        entry["issues"].extend(thread_issues)
        if entry["issues"] and entry["status"] == "ok":
            entry["status"] = "partial"
        roles[role] = entry
    return roles


def _boundary_snapshot(adb: Any, pids: dict[str, int | None]) -> dict[str, Any]:
    uptime_before = dc.read_uptime(adb)
    epoch_before = dc.read_device_epoch(adb)
    roles = _collect_roles(adb, pids, include_process=True)
    uptime_after = dc.read_uptime(adb)
    epoch_after = dc.read_device_epoch(adb)
    epoch_s = (
        (epoch_before + epoch_after) / 2.0
        if epoch_before is not None and epoch_after is not None
        else None
    )
    return {
        "uptime_before_s": uptime_before,
        "uptime_after_s": uptime_after,
        "uptime_s": (uptime_before + uptime_after) / 2.0,
        "epoch_before_s": epoch_before,
        "epoch_after_s": epoch_after,
        "epoch_s": epoch_s,
        "snapshot_skew_s": max(0.0, uptime_after - uptime_before),
        "roles": roles,
    }


def _thread_sample(adb: Any, pids: dict[str, int | None]) -> dict[str, Any]:
    uptime_s = dc.read_uptime(adb)
    epoch_s = dc.read_device_epoch(adb)
    return {
        "uptime_s": uptime_s,
        "epoch_s": epoch_s,
        "roles": _collect_roles(adb, pids, include_process=False),
    }


def check_cadence(start, samples, end, duration, period, attribution):
    times = [row["uptime_s"] for row in (start, *samples, end)]
    gaps = [b - a for a, b in zip(times, times[1:])]
    missed = max(0, math.ceil(duration / period) - 1 - len(samples))
    skew = max(start["snapshot_skew_s"], end["snapshot_skew_s"])
    if (missed or min(gaps) <= 0 or max(gaps) > 2 * period or
            skew > 1 or abs(times[-1] - times[0] - duration) > 1):
        attribution.update(valid=False, status="invalid_timing")
        attribution["validity"]["thread_coverage"] = False
        attribution["issues"].append("sampling_gap_or_boundary_skew")
    return {"missed_samples": missed, "max_gap_s": max(gaps),
            "mean_gap_s": sum(gaps) / len(gaps), "max_boundary_skew_s": skew}


def collect_thread_run(
    adb: Any,
    package: str,
    duration_s: float,
    sample_interval_s: float,
    metadata: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Run one thread sampling window without changing device state."""
    clk_tck = dc.read_clk_tck(adb)
    start_pids = dc.discover_pids(adb)
    window_start_mono = time.monotonic()
    window_start_epoch = time.time()
    start = _boundary_snapshot(adb, start_pids)
    start["clk_tck"] = clk_tck
    window_end_mono = window_start_mono + duration_s

    samples: list[dict[str, Any]] = []
    next_sample_mono = window_start_mono + sample_interval_s
    while next_sample_mono < window_end_mono:
        delay = next_sample_mono - time.monotonic()
        if delay > 0:
            time.sleep(delay)
        if time.monotonic() >= window_end_mono:
            break
        sample = _thread_sample(adb, start_pids)
        sample["sample_index"] = len(samples) + 1
        samples.append(sample)
        next_sample_mono += sample_interval_s
        while next_sample_mono <= time.monotonic():
            next_sample_mono += sample_interval_s

    delay = window_end_mono - time.monotonic()
    if delay > 0:
        time.sleep(delay)

    window_end_mono = time.monotonic()
    end_pids = dc.discover_pids(adb)
    end = _boundary_snapshot(adb, end_pids)
    end["clk_tck"] = clk_tck
    window_end_epoch = time.time()
    attribution = compute_thread_attribution(start, end, samples)
    boundary_overhead_s = (
        attribution["elapsed_s"] - duration_s
        if attribution["elapsed_s"] is not None
        else None
    )
    return {
        "meta": {
            "collected_at_utc": datetime.now(timezone.utc).isoformat(),
            "package": package,
            "duration_s": duration_s,
            "sample_interval_s": sample_interval_s,
            "clk_tck": clk_tck,
            "host_python": platform.python_version(),
            "host_platform": platform.platform(),
            "metadata": metadata,
            "sampling_scope": (
                "CPU counter sampling at boundaries and periodic points; "
                "threads created and exited entirely between sample points are "
                "not observed and scheduler traces are not implemented here"
            ),
        },
        "window": {
            "window_start_epoch_s": round(window_start_epoch, 6),
            "window_end_epoch_s": round(window_end_epoch, 6),
            "window_start_monotonic_s": round(window_start_mono, 6),
            "window_end_monotonic_s": round(window_end_mono, 6),
            "requested_duration_s": duration_s,
            "elapsed_s": attribution["elapsed_s"],
            "boundary_overhead_s": boundary_overhead_s,
            "samples_collected": len(samples),
            **check_cadence(start, samples, end, duration_s, sample_interval_s, attribution),
        },
        "pids_start": start_pids,
        "pids_end": end_pids,
        "start": start,
        "samples": samples,
        "end": end,
        "attribution": attribution,
    }


def write_thread_csv(path: Path, run: dict[str, Any]) -> None:
    rows = []
    for role, role_result in run["attribution"]["roles"].items():
        for thread in role_result.get("threads", []):
            rows.append(
                {
                    "role": role,
                    "pid": role_result.get("pid_start"),
                    "tid": thread.get("tid"),
                    "name": thread.get("name"),
                    "coverage": thread.get("coverage"),
                    "coverage_complete": thread.get("coverage_complete"),
                    "in_complete_thread_sum": thread.get("in_complete_thread_sum"),
                    "first_seen_sample": thread.get("first_seen_sample"),
                    "last_seen_sample": thread.get("last_seen_sample"),
                    "ticks": thread.get("ticks"),
                    "cpu_s": thread.get("cpu_s"),
                    "issue": thread.get("issue"),
                }
            )
    fieldnames = [
        "role",
        "pid",
        "tid",
        "name",
        "coverage",
        "coverage_complete",
        "in_complete_thread_sum",
        "first_seen_sample",
        "last_seen_sample",
        "ticks",
        "cpu_s",
        "issue",
    ]
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=fieldnames)
        writer.writeheader()
        writer.writerows(rows)


def _fmt(value: Any) -> str:
    if value is None:
        return "n/a"
    if isinstance(value, (int, float)):
        return f"{value:.4f}"
    return str(value)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--package", default=dc.DEFAULT_PACKAGE)
    parser.add_argument("--serial")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--duration", type=float, default=120.0)
    parser.add_argument("--sample-interval", type=float, default=SAMPLE_INTERVAL_S)
    parser.add_argument("--out", type=Path)
    parser.add_argument("--csv", type=Path)
    args = parser.parse_args()

    if args.duration <= 0:
        parser.error("--duration must be positive")
    if args.sample_interval <= 0:
        parser.error("--sample-interval must be positive")
    adb = dc.AdbClient(args.adb, args.serial, args.package)
    try:
        dc.check_target(adb)
        metadata = dc.collect_metadata(adb)
        run = collect_thread_run(
            adb,
            args.package,
            args.duration,
            args.sample_interval,
            metadata,
        )
    except Exception as error:
        print(f"[thread-cpu] collection failed: {error}", file=sys.stderr)
        return 2

    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(json.dumps(run, indent=2) + "\n", encoding="utf-8")
    if args.csv:
        write_thread_csv(args.csv, run)

    attribution = run["attribution"]
    for role in ROLES:
        role_result = attribution["roles"].get(role, {})
        top = role_result.get("threads", [])[:5]
        top_text = ", ".join(
            f"{item.get('name')}/{item.get('tid')}={_fmt(item.get('cpu_s'))}s({item.get('coverage')})"
            for item in top
        )
        print(
            f"{role}: process={_fmt(role_result.get('process_cpu_s'))}s "
            f"covered_threads={_fmt(role_result.get('thread_complete_cpu_s'))}s "
            f"partial={_fmt(role_result.get('thread_partial_observed_cpu_s'))}s "
            f"unattributed={_fmt(role_result.get('unattributed_cpu_s'))}s "
            f"coverage_valid={role_result.get('thread_coverage_valid')} "
            f"top=[{top_text}]"
        )
        if role_result.get("missing_coverage_issues"):
            print(
                f"{role}: missing_coverage={role_result['missing_coverage_issues']}"
            )
    print(
        f"[thread-cpu] valid={attribution['valid']} status={attribution['status']} "
        f"samples={attribution['sample_count']} elapsed={_fmt(attribution['elapsed_s'])}s"
    )
    if args.out:
        print(f"JSON: {args.out}")
    if args.csv:
        print(f"CSV: {args.csv}")
    return 0 if attribution["valid"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
