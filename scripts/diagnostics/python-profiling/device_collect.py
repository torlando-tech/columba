#!/usr/bin/env python3
"""Read-only boundary-snapshot CPU collector for the Columba Python debug APK.

Prerequisites: one adb-authorized device or emulator (or matching APKs already
installed), package ``network.columba.app.debug`` with a debuggable Python
backend build, and ``adb`` on PATH. The script uses ``run-as`` for app UID
process snapshots and file metadata. It does not install, clear data, edit the
profile, force-stop processes, or emit probe logs.

Each boundary snapshot collects device uptime, actual CLK_TCK, app and
:reticulum process /proc stat and io counters, ``dumpsys dbinfo`` Room pool
statement counters, and aggregate logcat markers. Interval math lives in
``cpu_metrics.py`` and is shared with the host bridge replay and its fixture
tests. No peer names, addresses, keys, messages, or raw log lines are exported.
"""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
import csv
import json
import math
import re
import shlex
import shutil
import subprocess
import sys
import time
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

SCRIPT_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPT_DIR.parents[2]
sys.path.insert(0, str(SCRIPT_DIR))

from cpu_metrics import (  # noqa: E402
    compute_interval,
    count_log_severities,
    parse_dbinfo,
    parse_epoch_log_window,
    parse_epoch_oldest_retained,
    parse_proc_io,
    parse_proc_stat,
    parse_uptime,
)

DEFAULT_PACKAGE = "network.columba.app.debug"
SERVICE_NAME_SUFFIX = ":reticulum"
DB_FILES = (
    "databases/columba_database",
    "databases/columba_database-wal",
    "databases/columba_database-shm",
    "files/reticulum/reticulum/storage/cache/announces.db",
    "files/reticulum/reticulum/storage/known_destinations.db",
    "files/reticulum/lxmf/lxmf/state.db",
)


class DeviceError(RuntimeError):
    pass


class AdbClient:
    def __init__(self, adb: str = "adb", serial: str | None = None, package: str = DEFAULT_PACKAGE):
        self.adb = adb
        self.serial = serial
        self.package = package
        # Plan 18 release-like arms: not debuggable, so run-as cannot work. On a
        # disposable root-mode device (userdebug emulator) the plain root shell
        # reaches the same files; run-as commands then degrade to root shells.
        # Default False keeps the phase-10 debug-package behavior byte-identical.
        self.root_mode = False

    def shell(self, command: str, timeout: float = 60.0) -> str:
        argv = [self.adb]
        if self.serial:
            argv.extend(["-s", self.serial])
        argv.extend(["shell", command])
        result = subprocess.run(
            argv, capture_output=True, text=True, timeout=timeout, check=False
        )
        if result.returncode != 0:
            detail = (result.stderr or result.stdout).strip().splitlines()
            raise DeviceError(
                f"adb shell failed ({result.returncode}): {detail[-1] if detail else command}"
            )
        return result.stdout

    def run_as(self, command: str, timeout: float = 60.0) -> str:
        if self.root_mode:
            # run-as starts in the app's data directory; the root shell must
            # cd there to keep relative app-file paths meaningful.
            prefix = f"cd /data/data/{shlex.quote(self.package)} && "
            return self.shell(f"{prefix}sh -c {shlex.quote(command)}", timeout=timeout)
        full = (
            f"run-as {shlex.quote(self.package)} "
            f"sh -c {shlex.quote(command)}"
        )
        return self.shell(full, timeout=timeout)

    def allow(self, command: str, *, run_as: bool = False, timeout: float = 60.0) -> str | None:
        try:
            return self.run_as(command, timeout=timeout) if run_as else self.shell(command, timeout=timeout)
        except (DeviceError, subprocess.TimeoutExpired):
            return None


def _first_int(text: str) -> int | None:
    for token in text.split():
        if token.isdigit():
            return int(token)
    return None


def _match_pid_listing(listing: str, package: str) -> tuple[int | None, int | None]:
    app_pid: int | None = None
    service_pid: int | None = None
    for line in listing.splitlines():
        parts = line.strip().split()
        if not parts or parts[0] in ("USER", "PID"):
            continue
        name = parts[-1]
        pid: int | None = None
        for token in parts[:3]:
            if token.isdigit():
                pid = int(token)
                break
        if pid is None:
            continue
        if name == package:
            app_pid = pid
        elif name.startswith(package + ":"):
            suffix = name.split(":", 1)[1]
            if suffix == "reticulum":
                service_pid = pid
    return app_pid, service_pid


def discover_pids(adb: AdbClient) -> dict[str, int | None]:
    """Return main app and :reticulum PIDs; fall back to ``ps -A``."""
    app_pid = _first_int(adb.allow(f"pidof {shlex.quote(adb.package)}") or "")
    service_pid = _first_int(
        adb.allow(f"pidof {shlex.quote(adb.package + SERVICE_NAME_SUFFIX)}") or "")
    if app_pid is None or service_pid is None:
        for command in ("ps -A -o PID,NAME", "ps -A"):
            listing = adb.allow(command) or ""
            found_app, found_service = _match_pid_listing(listing, adb.package)
            app_pid = app_pid if app_pid is not None else found_app
            service_pid = service_pid if service_pid is not None else found_service
            if app_pid is not None and service_pid is not None:
                break
    return {"app": app_pid, "service": service_pid}


def _read_proc_file(adb: AdbClient, pid: int, filename: str) -> str | None:
    command = f"cat /proc/{pid}/{filename}"
    text = adb.allow(command, run_as=True)
    if text is None or not text.strip():
        text = adb.allow(command)
    return text


def _process_snapshot(adb: AdbClient, role: str, pid: int | None) -> dict[str, Any]:
    if pid is None:
        return {"pid": None, "stat_ticks": None, "io": None, "issues": ["process_not_found"]}
    issues: list[str] = []
    stat_text = _read_proc_file(adb, pid, "stat")
    stat_ticks: dict[str, int] | None = None
    comm: str | None = None
    if stat_text:
        try:
            stat = parse_proc_stat(stat_text)
            if stat["pid"] != pid:
                issues.append("proc_stat_pid_mismatch")
            stat_ticks = {"user": stat["utime_ticks"], "system": stat["stime_ticks"]}
            comm = stat["comm"]
        except ValueError:
            issues.append("proc_stat_parse_failed")
    else:
        issues.append("missing_proc_stat")

    io_text = _read_proc_file(adb, pid, "io")
    io: dict[str, int] | None = None
    if io_text:
        parsed_io = parse_proc_io(io_text)
        if parsed_io:
            io = parsed_io
        else:
            issues.append("proc_io_parse_failed")
    else:
        issues.append("missing_proc_io")
    return {
        "pid": pid,
        "comm": comm,
        "stat_ticks": stat_ticks,
        "io": io,
        "issues": issues,
    }


def read_uptime(adb: AdbClient) -> float:
    text = adb.shell("cat /proc/uptime")
    try:
        return parse_uptime(text)
    except ValueError as error:
        raise DeviceError("unreadable /proc/uptime") from error


def read_clk_tck(adb: AdbClient) -> int:
    for command, run_as in (("getconf CLK_TCK", False), ("getconf CLK_TCK", True)):
        text = adb.allow(command, run_as=run_as)
        if text:
            value = _first_int(text.strip())
            if value is not None and value > 0:
                return value
    raise DeviceError(
        "CLK_TCK unavailable on device via getconf; refusing to guess process tick frequency"
    )


def read_device_epoch(adb: AdbClient) -> float | None:
    """Read device wall-clock epoch seconds; fraction is optional on toybox."""
    for command in ("date +%s.%N", "date +%s"):
        text = adb.allow(command, timeout=10.0)
        if not text:
            continue
        match = re.match(r"^\s*(\d+(?:\.\d+)?)", text)
        if match:
            value = float(match.group(1))
            if math.isfinite(value):
                return value
    return None


def read_app_uid(adb: AdbClient) -> int | None:
    """Return the installed package UID used to filter logcat."""
    text = adb.allow("id -u", run_as=True, timeout=10.0)
    value = _first_int(text or "")
    if value is not None and 10000 <= value < 100000:
        # Root-mode clients answer `id -u` with 0; fall through to dumpsys.
        return value
    package_text = adb.allow(
        f"dumpsys package {shlex.quote(adb.package)}", timeout=15.0
    )
    if not package_text:
        return None
    # Emulator dumpsys exposes `    uid=10224`; some builds use `userId=`.
    matched = _shell_match(package_text, r"userId=(\d+)") or _shell_match(
        package_text, r"\buid=(\d+)"
    )
    return _first_int(matched or "")


def check_target(adb: AdbClient) -> None:
    """run-as and the metadata paths below support the primary Android user only."""
    if not re.fullmatch(r"[A-Za-z0-9_.]+", adb.package):
        raise DeviceError("Invalid package name")
    if adb.shell("am get-current-user").strip() != "0":
        raise DeviceError("Only primary-user apps supported. Use a separate lab package.")
    uid = read_app_uid(adb)
    if uid is None or not 10000 <= uid < 100000:
        raise DeviceError("Cannot verify primary-user app UID")
    for pid in discover_pids(adb).values():
        if not pid or (adb.allow(f"stat -c %u /proc/{pid}", run_as=True) or "").strip() != str(uid):
            raise DeviceError("Both processes must be running under the selected package UID")


def check_window(interval: dict[str, Any], requested: float) -> None:
    """Reject mistimed intervals before per-metric aggregation."""
    elapsed = interval.get("elapsed_s")
    if elapsed is None or abs(elapsed - requested) > 1 or interval["snapshot_skew_s"] > 1:
        interval.update(valid=False, status="invalid_timing")
        interval["issues"].append("boundary_skew_or_duration_error_over_1s")
        interval["validity"] = dict.fromkeys(interval["validity"], False)


def _filter_columba_pools(
    pools: list[dict[str, Any]],
    pids: dict[str, int | None],
    package: str,
) -> list[dict[str, Any]]:
    allowed_pids = {pid for pid in pids.values() if pid is not None}
    allowed_names = {package, package + SERVICE_NAME_SUFFIX}
    return [
        pool
        for pool in pools
        if pool.get("pid") in allowed_pids
        and pool.get("process_name") in allowed_names
    ]


def collect_log_window(
    adb: AdbClient,
    uid: int | None,
    start_epoch: float | None,
    end_epoch: float | None,
) -> dict[str, Any]:
    """Collect UID-filtered logs since the boundary start and verify coverage.

    Coverage is proven by a one-line probe for the oldest retained log entry
    belonging to the same UID. If that timestamp is newer than the window
    start, entries at the start of the window may have been dropped by the
    circular buffer and the event metric is invalid. The bounded stream is
    filtered to [start_epoch, end_epoch] locally so logs emitted while the
    query runs are not attributed to the window.
    """
    coverage_issues: list[str] = []
    issues: list[str] = []
    window: dict[str, Any] = {
        "start_epoch": start_epoch,
        "end_epoch": end_epoch,
        "bounded_read_succeeded": False,
        "parsed_lines": 0,
        "in_window_lines": 0,
        "before_window_lines": 0,
        "after_window_lines": 0,
        "malformed_lines": 0,
        "ignored_headers": 0,
        "first_timestamp_epoch": None,
        "last_timestamp_epoch": None,
    }
    counts: dict[str, Any] = {}
    coverage: dict[str, Any] = {
        "uid": uid,
        "window_start_epoch": start_epoch,
        "window_end_epoch": end_epoch,
        "earliest_retained_epoch": None,
        "covered": False,
        "issues": [],
    }
    if uid is None:
        coverage_issues.append("missing_app_uid")
    if start_epoch is None or end_epoch is None:
        coverage_issues.append("missing_boundary_epoch")
    if coverage_issues:
        coverage["issues"] = coverage_issues
        return {"window": window, "counts": counts, "coverage": coverage, "issues": issues + coverage_issues}

    # With -d and -m 1, logcat dumps the oldest retained UID line and exits.
    # Android logcat rejects combining -m with -t, and -t 0.000000 would mean
    # "all logs since epoch 0". Do not use both options for the coverage probe.
    probe_text = adb.allow(
        f"logcat -d -v epoch --uid={uid} -m 1", timeout=15.0
    )
    earliest_retained = parse_epoch_oldest_retained(probe_text)
    coverage["earliest_retained_epoch"] = earliest_retained
    if earliest_retained is None:
        coverage_issues.append("log_coverage_probe_unavailable")
    elif earliest_retained > float(start_epoch):
        coverage_issues.append("log_buffer_precedes_window_start")

    bounded_text = adb.allow(
        f"logcat -v epoch --uid={uid} -t {float(start_epoch):.6f}", timeout=30.0
    )
    window["bounded_read_succeeded"] = bounded_text is not None
    parsed: dict[str, Any] | None = None
    if bounded_text is None:
        coverage_issues.append("bounded_logcat_read_failed")
    else:
        parsed = parse_epoch_log_window(
            bounded_text, float(start_epoch), float(end_epoch)
        )
        window.update(
            {
                "parsed_lines": parsed["parsed_lines"],
                "in_window_lines": parsed["in_window_lines"],
                "before_window_lines": parsed["before_window_lines"],
                "after_window_lines": parsed["after_window_lines"],
                "malformed_lines": parsed["malformed_lines"],
                "ignored_headers": parsed["ignored_headers"],
                "first_timestamp_epoch": parsed["first_timestamp_epoch"],
                "last_timestamp_epoch": parsed["last_timestamp_epoch"],
            }
        )
        counts = parsed["counts"]
        if parsed["malformed_lines"]:
            coverage_issues.append(f"logcat_malformed_lines:{parsed['malformed_lines']}")
            issues.append(f"logcat_malformed_lines:{parsed['malformed_lines']}")

    covered = (
        bounded_text is not None
        and earliest_retained is not None
        and earliest_retained <= float(start_epoch)
        and window["malformed_lines"] == 0
    )
    coverage["covered"] = covered
    coverage["issues"] = coverage_issues
    # Per-line shapes (severity, byte and GC counts) are computed inside the
    # collector from exactly the bounded stream the marker counts came from.
    # The raw text never leaves this function: records persist counts only.
    in_window_text = "\n".join(parsed["window_lines"]) if parsed is not None else ""
    shape = count_log_severities(in_window_text)
    shape["gc_lines"] = len(
        re.findall(r"GC freed|Mark sweep|Pause [A-Za-z]+", in_window_text)
    )
    return {
        "window": window,
        "counts": counts,
        "coverage": coverage,
        "issues": issues + coverage_issues,
        "log_shape": shape,
    }


def collect_snapshot(adb: AdbClient) -> dict[str, Any]:
    """Collect one boundary snapshot with device uptime before and after commands."""
    uptime_before = read_uptime(adb)
    # Independent probes overlap. Timings are offsets from the same host origin.
    origin = time.monotonic()
    timings = {}
    def timed(key, fn, *args, **kw):
        before = time.monotonic()
        result = fn(*args, **kw)
        timings[key] = [before - origin, time.monotonic() - origin]
        return result

    snapshot_issues: list[str] = []
    with ThreadPoolExecutor(max_workers=5) as pool:
        clock = pool.submit(read_clk_tck, adb)
        user = pool.submit(read_app_uid, adb)
        ids = pool.submit(discover_pids, adb)
        epoch_before = read_device_epoch(adb)
        pids = ids.result()
        procs = {role: pool.submit(timed, role, _process_snapshot, adb, role, pid)
                 for role, pid in pids.items()}
        # Never fall back to a global dump. On hardware that took over ten seconds.
        dbs = [pool.submit(timed, role + "_db", adb.allow, f"dumpsys dbinfo {pid}", timeout=10.0)
               for role, pid in pids.items() if pid]
        processes = {role: task.result() for role, task in procs.items()}
        parts = [task.result() for task in dbs]
        clk_tck = clock.result()
        uid = user.result()
    dbinfo_text = "\n".join(parts) if len(parts) == 2 and all(parts) else None
    db_filter_mode = "pid_scoped"
    parsed_pools = parse_dbinfo(dbinfo_text) if dbinfo_text is not None else []
    db_pools = _filter_columba_pools(parsed_pools, pids, adb.package)
    if dbinfo_text is None:
        snapshot_issues.append("missing_dumpsys_dbinfo")
    elif not db_pools and any(pid is not None for pid in pids.values()):
        snapshot_issues.append("no_columba_db_pools")

    uptime_after = read_uptime(adb)
    epoch_after = read_device_epoch(adb)
    if epoch_before is None or epoch_after is None:
        snapshot_issues.append("missing_device_epoch")
    if uid is None:
        snapshot_issues.append("missing_app_uid")
    for role, process in processes.items():
        snapshot_issues.extend(f"{role}:{issue}" for issue in process.get("issues", []))
    epoch_s = (
        (epoch_before + epoch_after) / 2.0
        if epoch_before is not None and epoch_after is not None
        else None
    )
    return {
        "uptime_s": (uptime_before + uptime_after) / 2.0,
        "uptime_before_s": uptime_before,
        "uptime_after_s": uptime_after,
        "epoch_before_s": epoch_before,
        "epoch_after_s": epoch_after,
        "epoch_s": epoch_s,
        "snapshot_skew_s": max(0.0, uptime_after - uptime_before),
        "clk_tck": clk_tck,
        "uid": uid,
        "pids": pids,
        "processes": processes,
        "db_pools": db_pools,
        "db_pool_count": len(db_pools),
        "db_collection_filter": db_filter_mode,
        "host_probe_offsets_s": timings,
        "snapshot_issues": snapshot_issues,
        "bridge": None,
        "bridge_unavailable": "default build has no active bridge probe counters",
    }


def parse_interface_types(config_text: str | None) -> list[str] | None:
    """Extract interface type names only; never addresses or keys."""
    if not config_text:
        return None
    types: list[str] = []
    for line in config_text.splitlines():
        match = re.match(r"^\s*type\s*=\s*([A-Za-z0-9_]+)\s*$", line)
        if match and match.group(1) not in types:
            types.append(match.group(1))
    return types


def parse_ls_size(text: str) -> int | None:
    for line in text.splitlines():
        stripped = line.strip()
        if not stripped or stripped.startswith("total "):
            continue
        parts = stripped.split()
        if not parts or not parts[0].startswith("-"):
            continue
        # ls -ln long format: perms links uid gid size ... name
        if len(parts) >= 5 and parts[4].isdigit():
            return int(parts[4])
    return None


def _shell_match(text: str | None, pattern: str) -> str | None:
    if not text:
        return None
    match = re.search(pattern, text, re.MULTILINE)
    return match.group(1).strip() if match else None


def _bool_match(text: str | None, pattern: str) -> bool | None:
    value = _shell_match(text, pattern)
    if value is None:
        return None
    return value.lower() == "true"


def collect_metadata(adb: AdbClient) -> dict[str, Any]:
    """Collect environment and device state without exporting peer/user data."""
    props: dict[str, str] = {}
    for prop in (
        "ro.product.model",
        "ro.product.manufacturer",
        "ro.build.version.release",
        "ro.build.version.sdk",
        "ro.build.id",
    ):
        value = adb.allow(f"getprop {prop}", timeout=15.0)
        props[prop] = value.strip() if value else None  # type: ignore[assignment]

    package_text = adb.allow(f"dumpsys package {shlex.quote(adb.package)}", timeout=30.0)
    version_code = _shell_match(package_text, r"^\s*versionCode=(\d+)")
    version_name = _shell_match(package_text, r"^\s*versionName=([^\s]+)")
    code_path = _shell_match(package_text, r"^\s*codePath=([^\s]+)")
    debuggable = "DEBUGGABLE" in (package_text or "")
    first_install_time = _shell_match(package_text, r"firstInstallTime=(.+)$")
    last_update_time = _shell_match(package_text, r"lastUpdateTime=(.+)$")

    pm_paths_text = adb.allow(f"pm path {shlex.quote(adb.package)}", timeout=15.0)
    apk_paths: list[str] = []
    if pm_paths_text:
        for line in pm_paths_text.splitlines():
            match = re.match(r"^package:(.+)\s*$", line.strip())
            if match:
                apk_paths.append(match.group(1).strip())
    apk_sha256: list[str] = []
    apk_hash_issues: list[str] = []
    for path in apk_paths:
        hash_text = adb.allow(f"sha256sum {shlex.quote(path)}", timeout=30.0)
        digest_match = re.match(r"^\s*([0-9a-fA-F]{64})\s+", hash_text or "")
        if digest_match:
            apk_sha256.append(digest_match.group(1).lower())
        else:
            apk_hash_issues.append("sha256sum_failed")
    if not apk_paths:
        apk_hash_issues.append("pm_path_empty")
    if code_path and apk_paths:
        normalized_code_path = code_path.rstrip("/")
        normalized_apk_paths = [
            path[:-len("/base.apk")] if path.endswith("/base.apk") else path
            for path in apk_paths
        ]
        code_path_matches = any(
            candidate == normalized_code_path for candidate in normalized_apk_paths
        )
    else:
        code_path_matches = None

    config_text = adb.allow(
        f"cat /data/data/{adb.package}/files/reticulum/reticulum/config", run_as=True, timeout=15.0
    )
    interface_types = parse_interface_types(config_text)

    db_sizes: dict[str, int | None] = {}
    for relative in DB_FILES:
        absolute = f"/data/data/{adb.package}/{relative}"
        listing = adb.allow(f"ls -ln {shlex.quote(absolute)}", run_as=True, timeout=15.0)
        db_sizes[relative] = parse_ls_size(listing) if listing else None

    power_text = adb.allow("dumpsys power", timeout=30.0)
    wakefulness = _shell_match(power_text, r"mWakefulness=(\w+)")
    wake_locks: list[str] = []
    if power_text:
        for line in power_text.splitlines():
            match = re.search(r"^\s*\S*WAKE_LOCK\s+'([^']+)'", line)
            if match and match.group(1) not in wake_locks:
                wake_locks.append(match.group(1))
        lock_count = _shell_match(power_text, r"Wake Locks:\s*size=(\d+)")
    else:
        lock_count = None

    battery_text = adb.allow("dumpsys battery", timeout=20.0)
    temperature = _shell_match(battery_text, r"^\s*temperature:\s*(-?\d+)")
    battery = {
        "ac_powered": _bool_match(battery_text, r"AC powered:\s*(true|false)"),
        "usb_powered": _bool_match(battery_text, r"USB powered:\s*(true|false)"),
        "wireless_powered": _bool_match(battery_text, r"Wireless powered:\s*(true|false)"),
        "level": _shell_match(battery_text, r"^\s*level:\s*(\d+)"),
        "status": _shell_match(battery_text, r"^\s*status:\s*(\d+)"),
        "temperature_c": int(temperature) / 10 if temperature is not None else None,
    }

    deviceidle_text = adb.allow("dumpsys deviceidle", timeout=30.0)
    idle = {
        "state": _shell_match(deviceidle_text, r"mState=([^,\s]+)"),
        "light_state": _shell_match(deviceidle_text, r"mLightState=([^,\s]+)"),
        "light_enabled": _bool_match(deviceidle_text, r"mLightEnabled=(true|false)"),
        "deep_enabled": _bool_match(deviceidle_text, r"mDeepEnabled=(true|false)"),
    }

    thermal_text = adb.allow("dumpsys thermalservice", timeout=20.0)
    thermal_status = _shell_match(thermal_text, r"^\s*Thermal Status:\s*(\d+)")

    window_text = adb.allow("dumpsys window", timeout=30.0)
    current_focus = _shell_match(window_text, r"mCurrentFocus=(.+)")
    if current_focus is not None:
        current_focus = current_focus[:200]
    policy_text = adb.allow("dumpsys window policy", timeout=30.0)
    lockscreen_showing = _bool_match(policy_text, r"mShowingLockscreen=(true|false)")
    keyguard_occluded = _bool_match(policy_text, r"mKeyguardOccluded=(true|false)")

    pins = repo_pins()
    git_head = _run_git(["rev-parse", "HEAD"])
    git_clean = _run_git(["status", "--porcelain=v1"]) in ("", None)
    return {
        "installed_apk_provenance": {
            "source": "pm path + on-device sha256sum of installed APK file(s)",
            "paths": apk_paths,
            "sha256": apk_sha256,
            "sha256_issues": apk_hash_issues,
            "code_path_matches_pm_path": code_path_matches,
            "first_install_time": first_install_time,
            "last_update_time": last_update_time,
            "note": (
                "Installed APK hashes identify what was measured; the repository "
                "HEAD below only identifies the profiling checkout and is not "
                "evidence of installed APK provenance."
            ),
        },
        "device": {
            "adb_serial_supplied": bool(adb.serial),
            "model": props.get("ro.product.model"),
            "manufacturer": props.get("ro.product.manufacturer"),
            "os_release": props.get("ro.build.version.release"),
            "sdk": props.get("ro.build.version.sdk"),
            "build_id": props.get("ro.build.id"),
        },
        "package": {
            "name": adb.package,
            "version_name": version_name,
            "version_code": int(version_code) if version_code else None,
            "code_path": code_path,
            "debuggable": debuggable,
            "first_install_time": first_install_time,
            "last_update_time": last_update_time,
        },
        "repository": {
            "head": git_head,
            "worktree_clean": git_clean,
            "branch": _run_git(["rev-parse", "--abbrev-ref", "HEAD"]),
            "pins": pins,
            "host_replay_interpreter": sys.executable,
            "host_replay_python": sys.version.split()[0],
        },
        "database_sizes_bytes": db_sizes,
        "configured_interface_types": interface_types,
        "power": {
            "wakefulness": wakefulness,
            "wake_lock_count": int(lock_count) if lock_count is not None else None,
            "wake_lock_tags": wake_locks[:20],
        },
        "battery": battery,
        "device_idle": idle,
        "thermal": {"status": thermal_status},
        "window": {
            "current_focus": current_focus,
            "lockscreen_showing": lockscreen_showing,
            "keyguard_occluded": keyguard_occluded,
        },
        "observer_state": "unavailable via adb without instrumentation; record screen visits manually",
        "interface_running_state": (
            "configured types only; verify intended interfaces are online via app/logcat"
        ),
    }


def repo_pins() -> dict[str, Any]:
    gradle = REPO_ROOT / "rns-backend-py" / "build.gradle.kts"
    if not gradle.exists():
        return {}
    text = gradle.read_text(encoding="utf-8")

    def sha(repo: str) -> str | None:
        match = re.search(
            rf"git\+https://github\.com/[^\"]*?/{re.escape(repo)}(?:\.git)?@([0-9a-f]{{40}})",
            text,
        )
        return match.group(1) if match else None

    def build_config(name: str) -> str | None:
        match = re.search(
            rf'buildConfigField\("String", "{name}", "\\"([^\\"]+)\\"', text
        )
        return match.group(1) if match else None

    python_version = None
    match = re.search(r'chaquopy\s*\{[\s\S]*?version\s*=\s*"([^"]+)"', text)
    if match:
        python_version = match.group(1)
    return {
        "rns_sha": sha("Reticulum"),
        "lxmf_sha": sha("LXMF"),
        "ble_reticulum_sha": sha("ble-reticulum"),
        "rns_version": build_config("PY_RNS_VERSION"),
        "lxmf_version": build_config("PY_LXMF_VERSION"),
        "chaquopy_cpython_target": python_version,
        "pinned_versions_doc": "rns-backend-py/PINNED_VERSIONS.md",
    }


def _run_git(args: list[str]) -> str | None:
    if not shutil.which("git"):
        return None
    result = subprocess.run(
        ["git", "-C", str(REPO_ROOT), *args],
        capture_output=True,
        text=True,
        check=False,
    )
    return result.stdout.strip() if result.returncode == 0 else None


def _median_range(values: list[float | int | None]) -> dict[str, Any]:
    present = [value for value in values if value is not None]
    if not present:
        return {"median": None, "min": None, "max": None, "count": 0}
    present.sort()
    middle = len(present) // 2
    median = (
        float(present[middle])
        if len(present) % 2
        else (float(present[middle - 1]) + float(present[middle])) / 2.0
    )
    return {"median": median, "min": present[0], "max": present[-1], "count": len(present)}


def aggregate_runs(runs: list[dict[str, Any]]) -> dict[str, Any]:
    valid = [run for run in runs if run["interval"]["valid"]]
    invalid = [run for run in runs if not run["interval"]["valid"]]

    def metric_valid(interval: dict[str, Any], key: str | None) -> bool:
        if key is None:
            return True
        return bool((interval.get("validity") or {}).get(key))

    def per_run_values(
        fn: Any,
        validity_key: str | None = None,
        extra_validity_key: str | None = None,
    ) -> list[Any]:
        selected = [
            run["interval"]
            for run in runs
            if metric_valid(run["interval"], validity_key)
            and metric_valid(run["interval"], extra_validity_key)
        ]
        return [fn(interval) for interval in selected]

    def io_per_min(interval: dict[str, Any], role: str, key: str) -> float | None:
        value = (interval.get("io_s") or {}).get(role, {}).get(key)
        elapsed = interval["elapsed_s"]
        if value is None or not elapsed or elapsed <= 0:
            return None
        return value * 60.0 / elapsed

    def db_per_min(interval: dict[str, Any], role: str) -> float | None:
        value = (interval.get("db_statements") or {}).get(role)
        elapsed = interval["elapsed_s"]
        if value is None or not elapsed or elapsed <= 0:
            return None
        return value * 60.0 / elapsed

    def db_exec_per_min(interval: dict[str, Any], role: str) -> float | None:
        value = (interval.get("db_execution_ms") or {}).get(role)
        elapsed = interval["elapsed_s"]
        if value is None or not elapsed or elapsed <= 0:
            return None
        return value * 60.0 / elapsed

    metrics = {
        "elapsed_s": per_run_values(lambda x: x.get("elapsed_s")),
        "cpu_s_app": per_run_values(lambda x: x["cpu_s"].get("app"), "cpu"),
        "cpu_s_service": per_run_values(lambda x: x["cpu_s"].get("service"), "cpu"),
        "cpu_s_total": per_run_values(lambda x: x["cpu_s"].get("total"), "cpu"),
        "cpu_s_per_min_app": per_run_values(lambda x: x["cpu_s_per_min"].get("app"), "cpu"),
        "cpu_s_per_min_service": per_run_values(
            lambda x: x["cpu_s_per_min"].get("service"), "cpu"
        ),
        "cpu_s_per_min_total": per_run_values(
            lambda x: x["cpu_s_per_min"].get("total"), "cpu"
        ),
        "cpu_per_event_ms_app": per_run_values(
            lambda x: x["rates"].get("cpu_per_event_ms_app"), "cpu", "events"
        ),
        "cpu_per_event_ms_service": per_run_values(
            lambda x: x["rates"].get("cpu_per_event_ms_service"), "cpu", "events"
        ),
        "cpu_per_event_ms_total": per_run_values(
            lambda x: x["rates"].get("cpu_per_event_ms_total"), "cpu", "events"
        ),
        "db_statements_app": per_run_values(
            lambda x: x["db_statements"].get("app"), "sql_statements"
        ),
        "db_statements_service": per_run_values(
            lambda x: x["db_statements"].get("service"), "sql_statements"
        ),
        "db_statements_total": per_run_values(
            lambda x: x["db_statements"].get("total"), "sql_statements"
        ),
        "db_statements_per_min_app": per_run_values(
            lambda x: db_per_min(x, "app"), "sql_statements"
        ),
        "db_statements_per_min_service": per_run_values(
            lambda x: db_per_min(x, "service"), "sql_statements"
        ),
        "db_statements_per_min_total": per_run_values(
            lambda x: (
                None
                if db_per_min(x, "app") is None or db_per_min(x, "service") is None
                else db_per_min(x, "app") + db_per_min(x, "service")
            ),
            "sql_statements",
        ),
        "db_execution_ms_app": per_run_values(
            lambda x: x["db_execution_ms"].get("app"), "sql_execution_ms"
        ),
        "db_execution_ms_service": per_run_values(
            lambda x: x["db_execution_ms"].get("service"), "sql_execution_ms"
        ),
        "db_execution_ms_total": per_run_values(
            lambda x: x["db_execution_ms"].get("total"), "sql_execution_ms"
        ),
        "db_execution_ms_per_min_app": per_run_values(
            lambda x: db_exec_per_min(x, "app"), "sql_execution_ms"
        ),
        "db_execution_ms_per_min_service": per_run_values(
            lambda x: db_exec_per_min(x, "service"), "sql_execution_ms"
        ),
        "db_execution_ms_per_min_total": per_run_values(
            lambda x: (
                None
                if db_exec_per_min(x, "app") is None
                or db_exec_per_min(x, "service") is None
                else db_exec_per_min(x, "app") + db_exec_per_min(x, "service")
            ),
            "sql_execution_ms",
        ),
        "logical_read_bytes_per_min_app": per_run_values(
            lambda x: io_per_min(x, "app", "rchar"), "io_logical"
        ),
        "logical_write_bytes_per_min_app": per_run_values(
            lambda x: io_per_min(x, "app", "wchar"), "io_logical"
        ),
        "storage_read_bytes_per_min_app": per_run_values(
            lambda x: io_per_min(x, "app", "read_bytes"), "io_storage"
        ),
        "storage_write_bytes_per_min_app": per_run_values(
            lambda x: io_per_min(x, "app", "write_bytes"), "io_storage"
        ),
        "logical_read_bytes_per_min_service": per_run_values(
            lambda x: io_per_min(x, "service", "rchar"), "io_logical"
        ),
        "logical_write_bytes_per_min_service": per_run_values(
            lambda x: io_per_min(x, "service", "wchar"), "io_logical"
        ),
        "storage_read_bytes_per_min_service": per_run_values(
            lambda x: io_per_min(x, "service", "read_bytes"), "io_storage"
        ),
        "storage_write_bytes_per_min_service": per_run_values(
            lambda x: io_per_min(x, "service", "write_bytes"), "io_storage"
        ),
        "logical_read_bytes_per_min_total": per_run_values(
            lambda x: (
                None
                if io_per_min(x, "app", "rchar") is None
                or io_per_min(x, "service", "rchar") is None
                else io_per_min(x, "app", "rchar") + io_per_min(x, "service", "rchar")
            ),
            "io_logical",
        ),
        "logical_write_bytes_per_min_total": per_run_values(
            lambda x: (
                None
                if io_per_min(x, "app", "wchar") is None
                or io_per_min(x, "service", "wchar") is None
                else io_per_min(x, "app", "wchar") + io_per_min(x, "service", "wchar")
            ),
            "io_logical",
        ),
        "storage_read_bytes_per_min_total": per_run_values(
            lambda x: (
                None
                if io_per_min(x, "app", "read_bytes") is None
                or io_per_min(x, "service", "read_bytes") is None
                else io_per_min(x, "app", "read_bytes") + io_per_min(x, "service", "read_bytes")
            ),
            "io_storage",
        ),
        "storage_write_bytes_per_min_total": per_run_values(
            lambda x: (
                None
                if io_per_min(x, "app", "write_bytes") is None
                or io_per_min(x, "service", "write_bytes") is None
                else io_per_min(x, "app", "write_bytes") + io_per_min(x, "service", "write_bytes")
            ),
            "io_storage",
        ),
        "events": per_run_values(lambda x: x["rates"].get("events"), "events"),
        "events_per_min": per_run_values(lambda x: x["rates"].get("events_per_min"), "events"),
        "app_processing_receipts": per_run_values(
            lambda x: x["events"].get("app_processing_receipts"), "events"
        ),
        "python_drops": per_run_values(lambda x: x["events"].get("python_drops"), "events"),
        "python_drops_observed_cumulative": per_run_values(
            lambda x: x["events"].get("python_drops_observed_cumulative"), "events"
        ),
        "event_losses": per_run_values(lambda x: x["events"].get("event_losses"), "events"),
        "snapshot_skew_s": per_run_values(lambda x: x["snapshot_skew_s"]),
    }
    validity_counts = {
        key: sum(
            1 for run in runs if bool((run["interval"].get("validity") or {}).get(key))
        )
        for key in (
            "cpu",
            "sql_statements",
            "sql_execution_ms",
            "io_logical",
            "io_storage",
            "events",
        )
    }
    summary: dict[str, Any] = {
        "repeat_count": len(runs),
        "valid_run_count": len(valid),
        "invalid_run_count": len(invalid),
        "metric_valid_counts": validity_counts,
        "insufficient_runs": len(valid) < 3,
        "insufficient_runs_by_metric": {
            key: count < 3 for key, count in validity_counts.items()
        },
        "log_covered_run_count": sum(
            1
            for run in runs
            if bool((run["interval"].get("log_coverage") or {}).get("covered"))
        ),
        "median_range": {key: _median_range(values) for key, values in metrics.items()},
        "runs_status": [
            {
                "repeat": run["repeat"],
                "valid": run["interval"]["valid"],
                "status": run["interval"]["status"],
                "issues": run["interval"]["issues"],
                "validity": run["interval"].get("validity"),
            }
            for run in runs
        ],
    }
    return summary


def write_csv(path: Path, runs: list[dict[str, Any]], aggregate: dict[str, Any]) -> None:
    fieldnames = [
        "kind",
        "arm",
        "repeat",
        "valid",
        "status",
        "elapsed_s",
        "cpu_s_app",
        "cpu_s_service",
        "cpu_s_total",
        "cpu_s_per_min_app",
        "cpu_s_per_min_service",
        "cpu_s_per_min_total",
        "cpu_per_event_ms_app",
        "cpu_per_event_ms_service",
        "cpu_per_event_ms_total",
        "db_statements_app",
        "db_statements_service",
        "db_statements_total",
        "db_statements_per_min_app",
        "db_statements_per_min_service",
        "db_statements_per_min_total",
        "db_execution_ms_app",
        "db_execution_ms_service",
        "db_execution_ms_total",
        "db_execution_ms_per_min_app",
        "db_execution_ms_per_min_service",
        "db_execution_ms_per_min_total",
        "db_pool_count_start_app",
        "db_pool_count_end_app",
        "db_pool_count_start_service",
        "db_pool_count_end_service",
        "validity_cpu",
        "validity_sql_statements",
        "validity_sql_execution_ms",
        "validity_io_logical",
        "validity_io_storage",
        "validity_events",
        "log_covered",
        "events",
        "event_stage",
        "app_processing_receipts",
        "events_per_min",
        "python_drops",
        "python_drops_observed_cumulative",
        "event_losses",
        "snapshot_skew_s",
        "issues",
    ]
    rows: list[dict[str, Any]] = []
    for run in runs:
        interval = run["interval"]
        rates = interval.get("rates") or {}
        events = interval.get("events") or {}
        validity = interval.get("validity") or {}
        processes = interval.get("processes") or {}
        rows.append(
            {
                "kind": "run",
                "arm": run["arm"],
                "repeat": run["repeat"],
                "valid": interval["valid"],
                "status": interval["status"],
                "elapsed_s": interval.get("elapsed_s"),
                "cpu_s_app": interval["cpu_s"].get("app"),
                "cpu_s_service": interval["cpu_s"].get("service"),
                "cpu_s_total": interval["cpu_s"].get("total"),
                "cpu_s_per_min_app": interval["cpu_s_per_min"].get("app"),
                "cpu_s_per_min_service": interval["cpu_s_per_min"].get("service"),
                "cpu_s_per_min_total": interval["cpu_s_per_min"].get("total"),
                "cpu_per_event_ms_app": rates.get("cpu_per_event_ms_app"),
                "cpu_per_event_ms_service": rates.get("cpu_per_event_ms_service"),
                "cpu_per_event_ms_total": rates.get("cpu_per_event_ms_total"),
                "db_statements_app": interval["db_statements"].get("app"),
                "db_statements_service": interval["db_statements"].get("service"),
                "db_statements_total": interval["db_statements"].get("total"),
                "db_statements_per_min_app": interval["db_statements_per_min"].get("app"),
                "db_statements_per_min_service": interval["db_statements_per_min"].get("service"),
                "db_statements_per_min_total": interval["db_statements_per_min"].get("total"),
                "db_execution_ms_app": interval["db_execution_ms"].get("app"),
                "db_execution_ms_service": interval["db_execution_ms"].get("service"),
                "db_execution_ms_total": interval["db_execution_ms"].get("total"),
                "db_execution_ms_per_min_app": interval["db_execution_ms_per_min"].get("app"),
                "db_execution_ms_per_min_service": interval["db_execution_ms_per_min"].get("service"),
                "db_execution_ms_per_min_total": interval["db_execution_ms_per_min"].get("total"),
                "db_pool_count_start_app": (processes.get("app") or {}).get("db_pool_count_start"),
                "db_pool_count_end_app": (processes.get("app") or {}).get("db_pool_count_end"),
                "db_pool_count_start_service": (processes.get("service") or {}).get("db_pool_count_start"),
                "db_pool_count_end_service": (processes.get("service") or {}).get("db_pool_count_end"),
                "validity_cpu": validity.get("cpu"),
                "validity_sql_statements": validity.get("sql_statements"),
                "validity_sql_execution_ms": validity.get("sql_execution_ms"),
                "validity_io_logical": validity.get("io_logical"),
                "validity_io_storage": validity.get("io_storage"),
                "validity_events": validity.get("events"),
                "log_covered": bool((interval.get("log_coverage") or {}).get("covered")),
                "events": rates.get("events"),
                "event_stage": events.get("event_stage"),
                "app_processing_receipts": events.get("app_processing_receipts"),
                "events_per_min": rates.get("events_per_min"),
                "python_drops": events.get("python_drops"),
                "python_drops_observed_cumulative": events.get(
                    "python_drops_observed_cumulative"
                ),
                "event_losses": events.get("event_losses"),
                "snapshot_skew_s": interval.get("snapshot_skew_s"),
                "issues": ";".join(interval.get("issues", [])),
            }
        )
    ranges = aggregate["median_range"]
    validity_counts = aggregate.get("metric_valid_counts", {})
    rows.append(
        {
            "kind": "aggregate",
            "arm": runs[0]["arm"] if runs else "",
            "repeat": aggregate["repeat_count"],
            "valid": aggregate["valid_run_count"],
            "status": f"valid={aggregate['valid_run_count']},invalid={aggregate['invalid_run_count']}",
            "elapsed_s": ranges["elapsed_s"]["median"],
            "cpu_s_app": ranges["cpu_s_app"]["median"],
            "cpu_s_service": ranges["cpu_s_service"]["median"],
            "cpu_s_total": ranges["cpu_s_total"]["median"],
            "cpu_s_per_min_app": ranges["cpu_s_per_min_app"]["median"],
            "cpu_s_per_min_service": ranges["cpu_s_per_min_service"]["median"],
            "cpu_s_per_min_total": ranges["cpu_s_per_min_total"]["median"],
            "cpu_per_event_ms_app": ranges["cpu_per_event_ms_app"]["median"],
            "cpu_per_event_ms_service": ranges["cpu_per_event_ms_service"]["median"],
            "cpu_per_event_ms_total": ranges["cpu_per_event_ms_total"]["median"],
            "db_statements_app": ranges["db_statements_app"]["median"],
            "db_statements_service": ranges["db_statements_service"]["median"],
            "db_statements_total": ranges["db_statements_total"]["median"],
            "db_statements_per_min_app": ranges["db_statements_per_min_app"]["median"],
            "db_statements_per_min_service": ranges["db_statements_per_min_service"]["median"],
            "db_statements_per_min_total": ranges["db_statements_per_min_total"]["median"],
            "db_execution_ms_app": ranges["db_execution_ms_app"]["median"],
            "db_execution_ms_service": ranges["db_execution_ms_service"]["median"],
            "db_execution_ms_total": ranges["db_execution_ms_total"]["median"],
            "db_execution_ms_per_min_app": ranges["db_execution_ms_per_min_app"]["median"],
            "db_execution_ms_per_min_service": ranges["db_execution_ms_per_min_service"]["median"],
            "db_execution_ms_per_min_total": ranges["db_execution_ms_per_min_total"]["median"],
            "validity_cpu": validity_counts.get("cpu"),
            "validity_sql_statements": validity_counts.get("sql_statements"),
            "validity_sql_execution_ms": validity_counts.get("sql_execution_ms"),
            "validity_io_logical": validity_counts.get("io_logical"),
            "validity_io_storage": validity_counts.get("io_storage"),
            "validity_events": validity_counts.get("events"),
            "log_covered": aggregate.get("log_covered_run_count"),
            "events": ranges["events"]["median"],
            "app_processing_receipts": ranges["app_processing_receipts"]["median"],
            "events_per_min": ranges["events_per_min"]["median"],
            "python_drops": ranges["python_drops"]["median"],
            "python_drops_observed_cumulative": ranges["python_drops_observed_cumulative"]["median"],
            "event_losses": ranges["event_losses"]["median"],
            "snapshot_skew_s": ranges["snapshot_skew_s"]["median"],
            "issues": aggregate["insufficient_runs"] and "insufficient_valid_runs" or "",
        }
    )
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=fieldnames)
        writer.writeheader()
        for row in rows:
            writer.writerow(row)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--package", default=DEFAULT_PACKAGE)
    parser.add_argument("--serial", help="adb serial; default uses adb's sole device")
    parser.add_argument("--adb", default="adb", help="adb executable path")
    parser.add_argument("--arm", default="quiet", help="label for the measured workload")
    parser.add_argument("--duration", type=float, default=120.0, help="window seconds")
    parser.add_argument("--repeats", type=int, default=3)
    parser.add_argument("--settle-seconds", type=float, default=0.0, help="wait before each window")
    parser.add_argument("--out", type=Path)
    parser.add_argument("--csv", type=Path)
    args = parser.parse_args()

    if args.duration <= 0:
        parser.error("--duration must be positive")
    if args.repeats <= 0:
        parser.error("--repeats must be positive")
    if args.settle_seconds < 0:
        parser.error("--settle-seconds must be non-negative")
    if not re.fullmatch(r"[A-Za-z0-9_.]+", args.package):
        parser.error("--package must be a valid Android package name")

    adb = AdbClient(args.adb, args.serial, args.package)
    try:
        check_target(adb)
        meta = collect_metadata(adb)
    except (DeviceError, subprocess.TimeoutExpired) as error:
        print(f"[device-collect] metadata failed: {error}", file=sys.stderr)
        return 2
    meta.update(
        {
            "collected_at_utc": datetime.now(timezone.utc).isoformat(),
            "arm": args.arm,
            "duration_s": args.duration,
            "repeats": args.repeats,
            "settle_seconds": args.settle_seconds,
            "measurement": "boundary snapshots of app and :reticulum processes plus bounded UID-filtered logs",
            "note": (
                "passive collector; use private_workload.py for controlled private "
                "traffic and thread_cpu.py for thread attribution"
            ),
            "log_collection": (
                "logcat -v epoch --uid=<app uid> -t <start epoch> filtered to the "
                "boundary epoch window; coverage checked against oldest retained UID log"
            ),
            "db_collection": "Columba app/:reticulum pools only; device-side awk filter requested",
        }
    )

    runs: list[dict[str, Any]] = []
    try:
        for repeat in range(1, args.repeats + 1):
            if args.settle_seconds:
                time.sleep(args.settle_seconds)
            print(
                f"[device-collect] arm={args.arm} repeat={repeat} duration={args.duration}s",
                file=sys.stderr,
                flush=True,
            )
            wall_started = time.monotonic()
            start = collect_snapshot(adb)
            time.sleep(max(0, wall_started + args.duration - time.monotonic()))
            end = collect_snapshot(adb)
            logs = collect_log_window(
                adb,
                start.get("uid"),
                start.get("epoch_s"),
                end.get("epoch_s"),
            )
            wall_elapsed = time.monotonic() - wall_started
            interval = compute_interval(start, end, logs)
            interval["snapshot_skew_s"] = max(start["snapshot_skew_s"], end["snapshot_skew_s"])
            interval["requested_duration_s"] = args.duration
            interval["boundary_overhead_s"] = (
                interval["elapsed_s"] - args.duration
                if interval.get("elapsed_s") is not None
                else None
            )
            check_window(interval, args.duration)
            runs.append(
                {
                    "arm": args.arm,
                    "repeat": repeat,
                    "requested_duration_s": args.duration,
                    "wall_elapsed_s": wall_elapsed,
                    "start": start,
                    "end": end,
                    "logs": logs,
                    "interval": interval,
                }
            )
            if interval.get("elapsed_s") is not None and interval["elapsed_s"] - args.duration > 2.0:
                print(
                    f"[device-collect] repeat={repeat} measurement interval "
                    f"{interval['elapsed_s']:.2f}s exceeds requested {args.duration:.2f}s "
                    "by boundary overhead; align workload windows explicitly",
                    file=sys.stderr,
                    flush=True,
                )
            print(
                f"[device-collect] repeat={repeat} valid={interval['valid']} "
                f"status={interval['status']} issues={interval['issues']}",
                file=sys.stderr,
                flush=True,
            )
    except (DeviceError, subprocess.TimeoutExpired) as error:
        print(f"[device-collect] collection failed: {error}", file=sys.stderr)
        return 2

    aggregate = aggregate_runs(runs)
    output = {
        "meta": meta,
        "aggregate": aggregate,
        "runs": runs,
        "unavailable_stages": [
            "producer attempts, Python queue accepts and queue depth (no active probes in default builds)",
            "Kotlin emits/rejections, Binder subscriber receipts and service commits beyond log markers",
            "listener latency, delivery latency, proof and call responsiveness",
            "short-lived thread coverage and scheduler wakeups (thread_cpu.py reports sampling gaps)",
            "active observers/visited screens (not observable via adb)",
            "active interface online state (configured types and logcat markers only)",
            "controlled replay ledger seeding, refusing TCP endpoint comparison and call/proof responsiveness",
            "energy, radio/thermal battery drain and physical flash wear",
        ],
    }

    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(json.dumps(output, indent=2) + "\n", encoding="utf-8")
    if args.csv:
        write_csv(args.csv, runs, aggregate)

    ranges = aggregate["median_range"]
    print(
        "device CPU_s/min median app={app} service={service} total={total}; "
        "SQL statements/min total={sql}; SQL execution ms/min total={sql_ms}; "
        "valid={valid}/{repeats}; insufficient={insufficient}; "
        "metric_valid={metric_valid}".format(
            app=_fmt(ranges["cpu_s_per_min_app"]["median"]),
            service=_fmt(ranges["cpu_s_per_min_service"]["median"]),
            total=_fmt(ranges["cpu_s_per_min_total"]["median"]),
            sql=_fmt(ranges["db_statements_per_min_total"]["median"]),
            sql_ms=_fmt(ranges["db_execution_ms_per_min_total"]["median"]),
            valid=aggregate["valid_run_count"],
            repeats=aggregate["repeat_count"],
            insufficient=aggregate["insufficient_runs"],
            metric_valid=aggregate["metric_valid_counts"],
        )
    )
    if args.out:
        print(f"JSON: {args.out}")
    if args.csv:
        print(f"CSV: {args.csv}")
    if aggregate["invalid_run_count"]:
        print(
            "[device-collect] some runs are incomplete or invalid; labeled in JSON/CSV",
            file=sys.stderr,
        )
    return 0


def _fmt(value: Any) -> str:
    if value is None:
        return "n/a"
    if isinstance(value, (int, float)):
        return f"{value:.4f}"
    return str(value)


if __name__ == "__main__":
    raise SystemExit(main())
