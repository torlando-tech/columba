"""Pure parsing and interval math for Columba CPU diagnostics.

The Android collector and the host bridge replay share this module. It has no
adb, RNS, or Android imports so the interval parser can be fixture-tested on a
normal Python interpreter.

SQL statement counts and SQL execution milliseconds are collected separately
from process CPU ticks. Missing or incomplete counters never silently produce a
valid aggregate: CPU, SQL statements, SQL execution time, logical I/O, storage
I/O and event-normalized rates each carry independent validity flags.
"""
from __future__ import annotations

import math
import re
from pathlib import Path
from typing import Any


def parse_proc_stat(text: str) -> dict[str, Any]:
    """Parse /proc/<pid>/stat ticks, including comm containing spaces."""
    line = next((line.strip() for line in text.splitlines() if line.strip()), "")
    if not line or ")" not in line:
        raise ValueError("missing /proc stat line")
    before, after = line.split("(", 1)
    pid = int(before.strip())
    comm, rest = after.rsplit(")", 1)
    fields = rest.split()
    if len(fields) <= 12:
        raise ValueError("truncated /proc stat fields")
    return {
        "pid": pid,
        "comm": comm,
        "state": fields[0],
        "utime_ticks": int(fields[11]),
        "stime_ticks": int(fields[12]),
    }


def parse_proc_io(text: str) -> dict[str, int]:
    """Parse /proc/<pid>/io. Missing lines are omitted, never synthesized."""
    values: dict[str, int] = {}
    for line in text.splitlines():
        match = re.match(r"^([a-z_]+):\s*(\d+)$", line.strip())
        if match:
            values[match.group(1)] = int(match.group(2))
    return values


def parse_dbinfo(text: str) -> list[dict[str, Any]]:
    """Parse dumpsys dbinfo blocks into every per-process pool in order.

    Columba has two connection pools for the same database in a process. Pools
    are retained in order and indexed per database path per process, never
    collapsed into a path-keyed dictionary. The final pool of a process is
    flushed before the next process header is read.
    """
    pools: list[dict[str, Any]] = []
    current: dict[str, Any] | None = None
    pid: int | None = None
    process_name: str | None = None
    path_ordinals: dict[str, int] = {}

    def flush_current() -> None:
        nonlocal current
        if current is not None:
            pools.append(current)
            current = None

    for line in text.splitlines():
        process_match = re.match(
            r"^\s*\*\* Database info for pid (\d+) \[(.+?)\] \*\*\s*$", line
        )
        if process_match:
            flush_current()
            pid = int(process_match.group(1))
            process_name = process_match.group(2).strip()
            path_ordinals = {}
            continue

        pool_match = re.match(r"^\s*Connection pool for (.+?):\s*$", line)
        if pool_match:
            flush_current()
            path = pool_match.group(1).strip()
            ordinal = path_ordinals.get(path, 0)
            path_ordinals[path] = ordinal + 1
            current = {
                "pid": pid,
                "process_name": process_name,
                "path": path,
                "pool_index": ordinal,
                "statements": None,
                "execution_ms": None,
            }
            continue

        if current is None:
            continue

        statements = re.match(r"\s*Total statements executed:\s*(\d+)\s*$", line)
        if statements:
            current["statements"] = int(statements.group(1))
            continue

        execution = re.match(r"\s*Total execution time \(ms\):\s*(\d+)\s*$", line)
        if execution:
            current["execution_ms"] = int(execution.group(1))

    flush_current()
    return pools


def parse_uptime(text: str) -> float:
    """First field of /proc/uptime is device monotonic uptime in seconds."""
    fields = text.split()
    if not fields:
        raise ValueError("empty uptime")
    value = float(fields[0])
    if not math.isfinite(value):
        raise ValueError("non-finite uptime")
    return value


# Plan 18: per-line severity/byte accounting for the same bounded window. The
# raw text is never exported; only counts and byte totals survive.
# Android logcat pads short tags before the colon ("libc    :"), so the tag
# and the colon may be separated by whitespace.
_LOGCAT_EPOCH_LINE = re.compile(
    r"^\s*(\d+(?:\.\d+)?)\s+(\d+)\s+(\d+)\s+([VDIWEF])\s+([A-Za-z0-9_.$-]+)\s*:(.*)$"
)


def count_log_severities(text: str) -> dict[str, Any]:
    """Count bounded logcat ``-v epoch`` lines by severity, tag category and bytes.

    ``epoch`` lines carry ``epoch pid tid LEVEL tag: message``. Categories are
    coarse: columba (Columba's own tags), selinux_audit (kernel avc audit
    spam), and other. Byte totals count the encoded UTF-8 length of the raw
    line, which bounds the logd write cost without exporting any message
    content.
    """
    # Actual Columba/backend logcat tags (MessageCollector, ServicePersistenceManager,
    # PythonEventBridge, ...) plus Columba-prefixed tags; otherwise app receipts
    # would land in "other" and understate the app category.
    app_log_tags = frozenset({
        "MessageCollector", "ServicePersistenceManager", "PythonEventBridge",
        "PythonRnsCore", "ReticulumService", "ReticulumServiceConn",
        "ReticulumServiceBinder", "ProcessAwareBackendModule",
        "AutoAnnounceManager", "IdentityResolutionManager",
        "ConversationLinkManager", "NotificationHelper", "ColumbaApplication",
        "RNS", "Reticulum", "LXMF", "python",
    })
    by_severity: dict[str, int] = {level: 0 for level in "VDIWEF"}
    bytes_by_severity: dict[str, int] = {level: 0 for level in "VDIWEF"}
    by_category: dict[str, int] = {"columba": 0, "selinux_audit": 0, "other": 0}
    bytes_by_category: dict[str, int] = dict(by_category)
    total_lines = 0
    total_bytes = 0
    for line in text.splitlines():
        match = _LOGCAT_EPOCH_LINE.match(line)
        if not match:
            continue
        level, tag = match.group(4), match.group(5)
        line_bytes = len(line.encode("utf-8"))
        total_lines += 1
        total_bytes += line_bytes
        by_severity[level] += 1
        bytes_by_severity[level] += line_bytes
        category = "other"
        if tag in app_log_tags or tag.startswith("Columba") or tag.startswith("network.columba"):
            category = "columba"
        elif "avc:" in line or "audit" in match.group(6)[:24]:
            category = "selinux_audit"
        by_category[category] += 1
        bytes_by_category[category] += line_bytes
    return {
        "lines": total_lines,
        "bytes": total_bytes,
        "by_severity": by_severity,
        "bytes_by_severity": bytes_by_severity,
        "by_category": by_category,
        "bytes_by_category": bytes_by_category,
    }


# Log markers observed on the tested Python backend revision. Counts are added
# without extracting hashes, keys, peer names, or message content.
_LOG_MARKERS: tuple[tuple[str, str], ...] = (
    ("incoming_processing", r"Processing announce: destHash="),
    ("service_persisted", r"Service persisted announce:"),
    ("service_skipped_no_write", r"Service skipped announce without a write:"),
    ("replay_skips", r"Ignoring replayed announce packet:"),
    ("stale_skips", r"Ignoring stale announce packet"),
    ("fallback_saves", r"Persisted announce to database \(fallback\):"),
    ("fallback_metadata_saves", r"Persisted announce metadata \(fallback\):"),
    (
        "storage_errors",
        r"Error persisting announce in service"
        r"|Failed to persist announce (?:metadata|to database) \(fallback\)",
    ),
    ("tcp_refusals", r"could not be established"),
    # Plan 18 refusal window: a reconnect attempt proves the refused port was
    # observed inside the window.
    ("reconnect_attempts", r"attempting to reconnect"),
)
_LOG_PATTERNS = [(key, re.compile(pattern)) for key, pattern in _LOG_MARKERS]
_STORAGE_FAILURES_RE = re.compile(r"Announce persistence failures=(\d+)")
_PYTHON_DROPS_RE = re.compile(
    r"announce dispatch backlog full \(\d+\), (\d+) announces dropped"
)
# Synthetic peer destination identifiers carried by the receipt log line. Only
# the distinct count is persisted; matched hash values stay in memory.
ANNOUNCE_DEST_RE = re.compile(r"Processing announce: destHash=([0-9a-fA-F]+)")


def parse_logcat_events(text: str) -> dict[str, Any]:
    """Count only aggregate diagnostics lines; cumulative counters use max."""
    counts: dict[str, Any] = {key: 0 for key, _ in _LOG_MARKERS}
    storage_failures = 0
    python_dropped = 0

    for line in text.splitlines():
        for key, pattern in _LOG_PATTERNS:
            if pattern.search(line):
                counts[key] += 1
        match = _STORAGE_FAILURES_RE.search(line)
        if match:
            storage_failures = max(storage_failures, int(match.group(1)))
        match = _PYTHON_DROPS_RE.search(line)
        if match:
            python_dropped = max(python_dropped, int(match.group(1)))

    counts["storage_failures_cumulative"] = storage_failures
    counts["python_dropped_cumulative"] = python_dropped
    return counts


def parse_epoch_log_window(
    text: str,
    start_epoch: float,
    end_epoch: float,
) -> dict[str, Any]:
    """Filter ``logcat -v epoch`` output to the boundary epoch window.

    The collector only retrieves logs since the window start; this parser keeps
    a strict upper bound at the end snapshot so markers emitted while the log
    query runs are not attributed to the measured interval. Timestamps are
    device wall-clock epoch seconds carried by logcat itself.
    """
    window_lines: list[str] = []
    malformed_lines = 0
    before_window_lines = 0
    after_window_lines = 0
    ignored_headers = 0
    timestamps: list[float] = []

    for raw in text.splitlines():
        stripped = raw.strip()
        if not stripped:
            continue
        if stripped.startswith("--------- beginning of"):
            ignored_headers += 1
            continue
        match = re.match(r"^(\d+(?:\.\d+)?)\s+", stripped)
        if not match:
            malformed_lines += 1
            continue
        timestamp = float(match.group(1))
        if not math.isfinite(timestamp):
            malformed_lines += 1
            continue
        timestamps.append(timestamp)
        if timestamp < start_epoch:
            before_window_lines += 1
            continue
        if timestamp > end_epoch:
            after_window_lines += 1
            continue
        window_lines.append(raw)

    window_text = "\n".join(window_lines)
    counts = parse_logcat_events(window_text) if window_lines else parse_logcat_events("")
    # Cumulative marker values observed inside the window are maxima, not deltas.
    counts["storage_failures_cumulative_max_in_window"] = counts.pop(
        "storage_failures_cumulative"
    )
    counts["python_dropped_cumulative_max_in_window"] = counts.pop(
        "python_dropped_cumulative"
    )
    # Event coverage independent of the number of logging statements: unique
    # destination hashes observed in the window (count only; hash values stay
    # in memory and are never recorded or exported).
    counts["distinct_announce_destinations"] = len(set(
        ANNOUNCE_DEST_RE.findall(window_text)
    ))
    return {
        "counts": counts,
        # Callers compute per-line shapes from this strict in-window list
        # inside the collector; the list itself is never persisted or exported.
        "window_lines": window_lines,
        "parsed_lines": len(timestamps),
        "in_window_lines": len(window_lines),
        "before_window_lines": before_window_lines,
        "after_window_lines": after_window_lines,
        "malformed_lines": malformed_lines,
        "ignored_headers": ignored_headers,
        "first_timestamp_epoch": min(timestamps) if timestamps else None,
        "last_timestamp_epoch": max(timestamps) if timestamps else None,
    }


def parse_epoch_oldest_retained(text: str | None) -> float | None:
    """Return the oldest retained epoch timestamp from a one-line UID probe."""
    if not text:
        return None
    timestamps: list[float] = []
    for raw in text.splitlines():
        stripped = raw.strip()
        if not stripped or stripped.startswith("--------- beginning of"):
            continue
        match = re.match(r"^(\d+(?:\.\d+)?)\s+", stripped)
        if match:
            value = float(match.group(1))
            if math.isfinite(value):
                timestamps.append(value)
    return min(timestamps) if timestamps else None


def percentile_nearest_rank(values: list[int | float], percentile: float) -> float | None:
    """Deterministic nearest-rank percentile (same as common latency reports)."""
    if not values or not 0 <= percentile <= 100:
        return None
    ordered = sorted(values)
    rank = max(1, math.ceil(percentile / 100.0 * len(ordered)))
    return float(ordered[rank - 1])


def summarize_ns(values_ns: list[int]) -> dict[str, Any]:
    if not values_ns:
        return {"count": 0, "p50_ms": None, "p95_ms": None, "p99_ms": None, "max_ms": None}
    return {
        "count": len(values_ns),
        "p50_ms": round(percentile_nearest_rank(values_ns, 50) / 1_000_000, 6),
        "p95_ms": round(percentile_nearest_rank(values_ns, 95) / 1_000_000, 6),
        "p99_ms": round(percentile_nearest_rank(values_ns, 99) / 1_000_000, 6),
        "max_ms": round(max(values_ns) / 1_000_000, 6),
    }


def _counter_delta(
    start: dict[str, Any] | None,
    end: dict[str, Any] | None,
    key: str,
) -> tuple[int | None, list[str]]:
    issues: list[str] = []
    if not start or not end:
        return None, ["missing_counter_source"]
    start_value = start.get(key)
    end_value = end.get(key)
    if start_value is None or end_value is None:
        return None, [f"missing_{key}"]
    delta = int(end_value) - int(start_value)
    if delta < 0:
        return None, [f"counter_reset_{key}"]
    return delta, issues


def _pool_entries(
    pools: list[dict[str, Any]] | None,
    pid: Any,
) -> list[tuple[str, int, dict[str, Any]]]:
    """Return (path, per-path pool ordinal, pool) entries for one process."""
    entries: list[tuple[str, int, dict[str, Any]]] = []
    auto_ordinals: dict[str, int] = {}
    for pool in pools or []:
        if pool.get("pid") != pid:
            continue
        path = pool.get("path")
        if not isinstance(path, str):
            continue
        explicit_index = pool.get("pool_index")
        if explicit_index is None:
            index = auto_ordinals.get(path, 0)
            auto_ordinals[path] = index + 1
        else:
            index = int(explicit_index)
        entries.append((path, index, pool))
    return entries


def _pool_label(path: str, index: int) -> str:
    """Stable pool label for diagnostics without exposing full device paths."""
    return f"{Path(path).name}#{index}"


def _pool_rows_and_validity(
    start_pools: list[tuple[str, int, dict[str, Any]]],
    end_pools: list[tuple[str, int, dict[str, Any]]],
    role_pid: Any,
) -> tuple[list[dict[str, Any]], bool, bool, list[str]]:
    """Match every pool by (path, ordinal) and compute SQL deltas."""
    start_by_key = {(path, index): pool for path, index, pool in start_pools}
    end_by_key = {(path, index): pool for path, index, pool in end_pools}
    keys = sorted(set(start_by_key) | set(end_by_key), key=lambda item: (item[0], item[1]))
    rows: list[dict[str, Any]] = []
    issues: list[str] = []
    statements_valid = bool(start_by_key) and bool(end_by_key)
    execution_valid = bool(start_by_key) and bool(end_by_key)
    if not start_by_key or not end_by_key:
        issues.append("missing_db_pool")

    for path, index in keys:
        start_pool = start_by_key.get((path, index))
        end_pool = end_by_key.get((path, index))
        label = _pool_label(path, index)
        row: dict[str, Any] = {
            "pid": role_pid,
            "path": path,
            "pool_index": index,
            "statements_delta": None,
            "execution_ms_delta": None,
            "coverage": "paired",
        }
        if start_pool is None:
            statements_valid = False
            execution_valid = False
            row["coverage"] = "new_pool"
            issues.append(f"new_pool_unpaired:{label}")
            if end_pool is not None:
                if end_pool.get("statements") is None:
                    issues.append(f"missing_statements:{label}")
                else:
                    row["statements_delta"] = int(end_pool["statements"])
                if end_pool.get("execution_ms") is None:
                    issues.append(f"missing_execution_ms:{label}")
                else:
                    row["execution_ms_delta"] = int(end_pool["execution_ms"])
        elif end_pool is None:
            statements_valid = False
            execution_valid = False
            row["coverage"] = "closed_pool"
            issues.append(f"pool_closed:{label}")
        else:
            if start_pool.get("statements") is None:
                statements_valid = False
                issues.append(f"missing_start_statements:{label}")
            elif end_pool.get("statements") is None:
                statements_valid = False
                issues.append(f"missing_statements:{label}")
            else:
                delta = int(end_pool["statements"]) - int(start_pool["statements"])
                if delta < 0:
                    statements_valid = False
                    issues.append(f"statements_reset:{label}")
                else:
                    row["statements_delta"] = delta

            if start_pool.get("execution_ms") is None:
                execution_valid = False
                issues.append(f"missing_start_execution_ms:{label}")
            elif end_pool.get("execution_ms") is None:
                execution_valid = False
                issues.append(f"missing_execution_ms:{label}")
            else:
                delta = int(end_pool["execution_ms"]) - int(start_pool["execution_ms"])
                if delta < 0:
                    execution_valid = False
                    issues.append(f"execution_ms_reset:{label}")
                else:
                    row["execution_ms_delta"] = delta
        rows.append(row)

    return rows, statements_valid, execution_valid, issues


def _role_interval(
    start_process: dict[str, Any] | None,
    end_process: dict[str, Any] | None,
    clk_tck: int,
    start_pools: list[dict[str, Any]] | None,
    end_pools: list[dict[str, Any]] | None,
    role: str,
) -> dict[str, Any]:
    output: dict[str, Any] = {
        "status": "ok",
        "pid_start": None,
        "pid_end": None,
        "cpu_s": None,
        "cpu_ticks_delta": None,
        "cpu_valid": False,
        "io": None,
        "io_logical_valid": False,
        "io_storage_valid": False,
        "db_pool_count_start": 0,
        "db_pool_count_end": 0,
        "db_statements": None,
        "db_statements_valid": False,
        "db_statements_by_pool": [],
        "db_execution_ms": None,
        "db_execution_ms_valid": False,
        "db_execution_ms_by_pool": [],
        "issues": [],
    }
    if not start_process or not end_process:
        output["status"] = "missing"
        output["issues"].append("missing_process_snapshot")
        return output

    start_pid = start_process.get("pid")
    end_pid = end_process.get("pid")
    output["pid_start"] = start_pid
    output["pid_end"] = end_pid

    if start_pid is None or end_pid is None:
        output["status"] = "missing"
        output["issues"].append("missing_pid")
        return output
    if start_pid != end_pid:
        output["status"] = "pid_reset"
        output["issues"].append("pid_changed")
        return output

    start_stat = start_process.get("stat_ticks") or {}
    end_stat = end_process.get("stat_ticks") or {}
    if all(k in start_stat for k in ("user", "system")) and all(
        k in end_stat for k in ("user", "system")
    ):
        user_delta = int(end_stat["user"]) - int(start_stat["user"])
        system_delta = int(end_stat["system"]) - int(start_stat["system"])
        if user_delta < 0 or system_delta < 0:
            output["status"] = "counter_reset"
            output["issues"].append("proc_stat_reset")
        else:
            output["cpu_ticks_delta"] = user_delta + system_delta
            output["cpu_s"] = (user_delta + system_delta) / clk_tck
            output["cpu_valid"] = True
    else:
        output["issues"].append("missing_proc_stat")

    start_io = start_process.get("io")
    end_io = end_process.get("io")
    if isinstance(start_io, dict) and isinstance(end_io, dict):
        io_delta: dict[str, int | None] = {}
        io_keys = ("rchar", "wchar", "read_bytes", "write_bytes")
        logical_valid = True
        storage_valid = True
        for key in io_keys:
            if key in start_io and key in end_io:
                delta = int(end_io[key]) - int(start_io[key])
                if delta < 0:
                    io_delta[key] = None
                    output["issues"].append(f"io_reset_{key}")
                    if key in ("rchar", "wchar"):
                        logical_valid = False
                    else:
                        storage_valid = False
                else:
                    io_delta[key] = delta
            else:
                io_delta[key] = None
                output["issues"].append(f"missing_io_{key}")
                if key in ("rchar", "wchar"):
                    logical_valid = False
                else:
                    storage_valid = False
        output["io"] = io_delta
        output["io_logical_valid"] = logical_valid
        output["io_storage_valid"] = storage_valid
    else:
        output["issues"].append("missing_proc_io")

    start_entries = _pool_entries(start_pools, start_pid)
    end_entries = _pool_entries(end_pools, end_pid)
    output["db_pool_count_start"] = len(start_entries)
    output["db_pool_count_end"] = len(end_entries)
    rows, statements_valid, execution_valid, pool_issues = _pool_rows_and_validity(
        start_entries, end_entries, start_pid
    )
    output["db_statements_by_pool"] = rows
    output["db_execution_ms_by_pool"] = rows
    output["issues"].extend(pool_issues)
    output["db_statements_valid"] = statements_valid
    output["db_execution_ms_valid"] = execution_valid
    if statements_valid:
        output["db_statements"] = sum(row["statements_delta"] for row in rows)
    if execution_valid:
        output["db_execution_ms"] = sum(row["execution_ms_delta"] for row in rows)

    if output["issues"] and output["status"] == "ok":
        output["status"] = "partial"
    return output


def _delta_map(
    start: dict[str, Any] | None,
    end: dict[str, Any] | None,
    keys: set[str],
) -> tuple[dict[str, int | None], list[str]]:
    if not start or not end:
        return {}, ["missing_counter_source"]
    deltas: dict[str, int | None] = {}
    issues: list[str] = []
    for key in sorted(keys):
        delta, key_issues = _counter_delta(start, end, key)
        deltas[key] = delta
        issues.extend(key_issues)
    return deltas, issues


def _logs_validity(logs: dict[str, Any] | None) -> tuple[dict[str, Any], bool, list[str]]:
    """Extract bounded-window log counts and independent coverage validity."""
    if not isinstance(logs, dict):
        return {}, False, ["missing_log_interval"]
    coverage = logs.get("coverage") if isinstance(logs.get("coverage"), dict) else {}
    window = logs.get("window") if isinstance(logs.get("window"), dict) else {}
    counts = logs.get("counts") if isinstance(logs.get("counts"), dict) else {}
    issues: list[str] = []
    covered = bool(coverage.get("covered"))
    bounded_ok = bool(window.get("bounded_read_succeeded"))
    malformed = int(window.get("malformed_lines") or 0)
    if not covered:
        issues.extend(coverage.get("issues") or ["log_coverage_not_verified"])
    if not bounded_ok:
        issues.append("bounded_logcat_read_failed")
    if malformed:
        issues.append(f"logcat_malformed_lines:{malformed}")
    if not counts:
        issues.append("missing_log_counts")
    valid = covered and bounded_ok and malformed == 0 and bool(counts)
    return counts, valid, issues


def compute_interval(
    start: dict[str, Any],
    end: dict[str, Any],
    logs: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Compute one measurement interval from two boundary snapshots.

    ``logs`` is the bounded, UID-filtered log collection covering the boundary
    epoch window. Full logcat snapshots are never subtracted. Invalid intervals
    (empty, PID reset, counter resets, missing counters or unverified log
    coverage) retain observed partial fields but never turn missing counters
    into false valid totals or negative rates.
    """
    result: dict[str, Any] = {
        "valid": False,
        "status": "ok",
        "issues": [],
        "elapsed_s": None,
        "clk_tck": None,
        "cpu_s": {"app": None, "service": None, "total": None},
        "cpu_s_per_min": {"app": None, "service": None, "total": None},
        "io_s": {},
        "db_statements": {"app": None, "service": None, "total": None},
        "db_statements_per_min": {"app": None, "service": None, "total": None},
        "db_statements_by_pool": {"app": [], "service": []},
        "db_execution_ms": {"app": None, "service": None, "total": None},
        "db_execution_ms_per_min": {"app": None, "service": None, "total": None},
        "db_execution_ms_by_pool": {"app": [], "service": []},
        "log_counts": {},
        "log_coverage": {},
        "log_valid": False,
        "events": {},
        "rates": {},
        "validity": {
            "cpu": False,
            "sql_statements": False,
            "sql_execution_ms": False,
            "io_logical": False,
            "io_storage": False,
            "events": False,
        },
    }

    start_uptime = start.get("uptime_s")
    end_uptime = end.get("uptime_s")
    if start_uptime is None or end_uptime is None:
        result["status"] = "incomplete"
        result["issues"].append("missing_uptime")
        return result

    elapsed_s = float(end_uptime) - float(start_uptime)
    if not math.isfinite(elapsed_s) or elapsed_s <= 0:
        result["status"] = "empty_interval"
        result["elapsed_s"] = max(0.0, elapsed_s) if math.isfinite(elapsed_s) else 0.0
        result["issues"].append("non_positive_elapsed")
        return result
    result["elapsed_s"] = elapsed_s

    clk_tck = end.get("clk_tck") or start.get("clk_tck")
    if not isinstance(clk_tck, int) or clk_tck <= 0:
        result["status"] = "incomplete"
        result["issues"].append("missing_clk_tck")
        return result
    if start.get("clk_tck") not in (None, clk_tck):
        result["issues"].append("clk_tck_changed")
    result["clk_tck"] = clk_tck

    start_processes = start.get("processes") or {}
    end_processes = end.get("processes") or {}
    start_pools = start.get("db_pools") or []
    end_pools = end.get("db_pools") or []

    role_results = {
        role: _role_interval(
            start_processes.get(role),
            end_processes.get(role),
            clk_tck,
            start_pools,
            end_pools,
            role,
        )
        for role in ("app", "service")
    }

    pid_reset = any(item["status"] == "pid_reset" for item in role_results.values())
    counter_reset = any(item["status"] == "counter_reset" for item in role_results.values())
    aggregate_valid = True
    for role, item in role_results.items():
        result["cpu_s"][role] = item["cpu_s"]
        result["db_statements"][role] = item["db_statements"]
        result["db_statements_by_pool"][role] = item["db_statements_by_pool"]
        result["db_execution_ms"][role] = item["db_execution_ms"]
        result["db_execution_ms_by_pool"][role] = item["db_execution_ms_by_pool"]
        if item["cpu_s"] is None:
            aggregate_valid = False
        else:
            result["cpu_s_per_min"][role] = item["cpu_s"] * 60.0 / elapsed_s
        if item["db_statements"] is not None:
            result["db_statements_per_min"][role] = (
                item["db_statements"] * 60.0 / elapsed_s
            )
        if item["db_execution_ms"] is not None:
            result["db_execution_ms_per_min"][role] = (
                item["db_execution_ms"] * 60.0 / elapsed_s
            )
        io = item["io"]
        if io is not None:
            result["io_s"][role] = io
        result["issues"].extend(f"{role}:{issue}" for issue in item["issues"])

    if role_results["app"]["cpu_s"] is not None and role_results["service"]["cpu_s"] is not None:
        total_cpu = role_results["app"]["cpu_s"] + role_results["service"]["cpu_s"]
        result["cpu_s"]["total"] = total_cpu
        result["cpu_s_per_min"]["total"] = total_cpu * 60.0 / elapsed_s
    if role_results["app"]["db_statements"] is not None and role_results["service"]["db_statements"] is not None:
        total_statements = (
            role_results["app"]["db_statements"] + role_results["service"]["db_statements"]
        )
        result["db_statements"]["total"] = total_statements
        result["db_statements_per_min"]["total"] = total_statements * 60.0 / elapsed_s
    if role_results["app"]["db_execution_ms"] is not None and role_results["service"]["db_execution_ms"] is not None:
        total_execution_ms = (
            role_results["app"]["db_execution_ms"]
            + role_results["service"]["db_execution_ms"]
        )
        result["db_execution_ms"]["total"] = total_execution_ms
        result["db_execution_ms_per_min"]["total"] = (
            total_execution_ms * 60.0 / elapsed_s
        )

    log_counts, logs_valid, log_issues = _logs_validity(logs)
    if logs is not None:
        result["log_counts"] = log_counts
        result["log_valid"] = logs_valid
        result["log_coverage"] = (
            logs.get("coverage") if isinstance(logs.get("coverage"), dict) else {}
        )
        result["issues"].extend(f"logs:{issue}" for issue in log_issues)

    bridge_start = start.get("bridge")
    bridge_end = end.get("bridge")
    bridge_valid = False
    bridge_events: dict[str, Any] = {}
    if isinstance(bridge_start, dict) and isinstance(bridge_end, dict):
        bridge_keys = {"attempts", "accepts", "callbacks", "dropped"}
        bridge_deltas, bridge_issues = _delta_map(bridge_start, bridge_end, bridge_keys)
        result["issues"].extend(f"bridge:{issue}" for issue in bridge_issues)
        attempts = bridge_deltas.get("attempts")
        accepts = bridge_deltas.get("accepts")
        callbacks = bridge_deltas.get("callbacks")
        dropped = bridge_deltas.get("dropped")
        if accepts is None and attempts is not None and dropped is not None:
            accepts = max(0, attempts - dropped)
        losses = None
        if accepts is not None and callbacks is not None:
            losses = max(0, accepts - callbacks)
        total_loss = None
        if losses is not None or dropped is not None:
            total_loss = (losses or 0) + (dropped or 0)
        bridge_events = {
            "attempts": attempts,
            "queue_accepts": accepts,
            "backend_callbacks": callbacks,
            "app_processing_receipts": None,
            "python_drops": dropped,
            "queue_losses": losses,
            "event_losses": total_loss,
            "outstanding_end": bridge_end.get("outstanding"),
            "event_stage": "python_bridge_callbacks",
        }
        bridge_valid = not bridge_issues and all(
            value is not None for value in (attempts, accepts, callbacks, dropped)
        )
        result["events"] = bridge_events

    events_valid = False
    if bridge_valid:
        events_valid = True
    elif logs is not None:
        receipts = log_counts.get("incoming_processing") if logs_valid else None
        dropped_observed = log_counts.get("python_dropped_cumulative_max_in_window")
        result["events"] = {
            "attempts": None,
            "queue_accepts": None,
            "backend_callbacks": None,
            # MessageCollector processing is an app-side receipt, not a
            # backend emission/subscriber callback.
            "app_processing_receipts": receipts,
            "python_drops": None,
            "python_drops_observed_cumulative": dropped_observed,
            "queue_losses": None,
            "event_losses": None,
            "outstanding_end": None,
            "event_stage": "app_message_collector_receipts",
        }
        events_valid = logs_valid and receipts is not None

    events_for_rates = None
    if events_valid:
        if bridge_valid and bridge_events.get("backend_callbacks") is not None:
            events_for_rates = bridge_events["backend_callbacks"]
        elif result["events"].get("app_processing_receipts") is not None:
            events_for_rates = result["events"]["app_processing_receipts"]

    if events_for_rates is not None:
        result["rates"]["events"] = events_for_rates
        result["rates"]["events_per_s"] = events_for_rates / elapsed_s
        result["rates"]["events_per_min"] = events_for_rates * 60.0 / elapsed_s
        if result["cpu_s"]["total"] is not None and events_for_rates > 0:
            result["rates"]["cpu_per_event_ms_total"] = (
                result["cpu_s"]["total"] / events_for_rates * 1000.0
            )
        if result["cpu_s"]["app"] is not None and events_for_rates > 0:
            result["rates"]["cpu_per_event_ms_app"] = (
                result["cpu_s"]["app"] / events_for_rates * 1000.0
            )
        if result["cpu_s"]["service"] is not None and events_for_rates > 0:
            result["rates"]["cpu_per_event_ms_service"] = (
                result["cpu_s"]["service"] / events_for_rates * 1000.0
            )

    cpu_valid = (
        aggregate_valid
        and not pid_reset
        and not counter_reset
        and bool(role_results["app"]["cpu_valid"])
        and bool(role_results["service"]["cpu_valid"])
    )
    validity = {
        "cpu": cpu_valid,
        "sql_statements": bool(role_results["app"]["db_statements_valid"])
        and bool(role_results["service"]["db_statements_valid"]),
        "sql_execution_ms": bool(role_results["app"]["db_execution_ms_valid"])
        and bool(role_results["service"]["db_execution_ms_valid"]),
        "io_logical": bool(role_results["app"]["io_logical_valid"])
        and bool(role_results["service"]["io_logical_valid"]),
        "io_storage": bool(role_results["app"]["io_storage_valid"])
        and bool(role_results["service"]["io_storage_valid"]),
        "events": events_valid,
    }
    result["validity"] = validity

    if pid_reset:
        result["status"] = "pid_reset"
    elif counter_reset:
        result["status"] = "counter_reset"
    elif any(item["status"] in ("missing",) for item in role_results.values()):
        result["status"] = "incomplete"
    elif result["issues"] or any(
        item["status"] == "partial" for item in role_results.values()
    ):
        result["status"] = "partial"
    elif not all(validity.values()):
        result["status"] = "partial"

    result["valid"] = (
        not pid_reset
        and not counter_reset
        and result["status"] in ("ok", "partial")
        and all(validity.values())
    )
    result["processes"] = role_results
    return result
