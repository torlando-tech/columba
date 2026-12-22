#!/usr/bin/env python3
"""Aggregate plan-18 arm windows into a compact comparison table.

Usage:
    python3 scripts/diagnostics/python-profiling/summarize_variant_matrix.py \
        /tmp/columba-18-run [--csv out.csv]

Reads the window JSONs written by variant_matrix.py (arm-mode-repeat.json plus
metadata-<arm>.json) and produces:

- per arm × workload medians and ranges for CPU s/min (app, service, total),
  CPU s per calibrated announce (receipts divided by the arm's warmup
  receipts-per-event multiplier; cost per receipt line is reported
  separately), SQL statements/ms per min,
  logical and storage write MiB/min, log lines/bytes by severity and category,
  and GC line counts;
- the debug-vs-release gap for matched workloads (quiet-subtracted like the
  phase-10 summary), the sentry increment in that consent state, and the
  kotlin-backend context rows;
- explicit missing-measurement markers for every counter whose validity flag
  did not hold, and aggregate counts of failed/invalid windows.

Raw log text is never exported: only counts and byte totals survive.
"""
from __future__ import annotations

import argparse
import csv
import json
import sys
from pathlib import Path
from statistics import median
from typing import Any

WORKLOADS = ("quiet", "steady", "bursty", "refusal")


def load_run(out: Path) -> tuple[list[dict], dict, dict]:
    index = json.loads((out / "index.json").read_text())
    # Per-arm warmup calibration (receipts per event) lives in the metadata
    # sidecars; overlay it so compact() can normalize receipts to announces.
    metadata: dict[str, dict[str, Any]] = {}
    for arm in index.get("arms", []):
        meta_path = out / f"metadata-{arm}.json"
        if meta_path.exists():
            metadata[arm] = json.loads(meta_path.read_text())
    rows = []
    for entry in index["results"]:
        path = out / entry["path"]
        if not path.exists():
            # A window listed in the index whose file is missing is an error
            # record, never silently skipped: metrics stay unavailable for it.
            rows.append({"arm": entry["arm"], "mode": entry["mode"],
                         "repeat": entry["repeat"],
                         "error": "missing_window_file"})
            continue
        record = json.loads(path.read_text())
        if "error" in record:
            rows.append({"arm": entry["arm"], "mode": entry["mode"],
                         "repeat": entry["repeat"], "error": record["error"]})
            continue
        rows.append({**record, "arm": entry["arm"], "mode": entry["mode"],
                     "repeat": entry["repeat"],
                     "receipts_per_event":
                         metadata.get(entry["arm"], {}).get("receipts_per_event")})
    return rows, index, metadata


def compact(record: dict) -> dict:
    interval = record["interval"]
    counts = record["logs"]["counts"]
    validity = interval["validity"]
    elapsed = interval["elapsed_s"]
    receipts = counts.get("incoming_processing") if validity["events"] else None

    def elapsed_ok() -> bool:
        return elapsed is not None and elapsed > 0

    def rate(role: str, field: str, key: str) -> float | None:
        return interval[field][role] * 60 / elapsed if validity[key] and elapsed_ok() else None

    def writes(role: str, field: str, key: str) -> float | None:
        if not validity[key] or not elapsed_ok():
            return None
        value = (interval.get("io_s") or {}).get(role, {}).get(field)
        return None if value is None else value * 60 / elapsed / 1048576

    shape = record.get("log_shape") or {}
    multiplier = record.get("receipts_per_event") or 0.0
    announces = receipts / multiplier if receipts and multiplier > 0 else None
    row = dict(
        arm=record["arm"], mode=record["mode"], repeat=record["repeat"],
        seconds=elapsed, boundary_skew_s=interval["snapshot_skew_s"],
        scheduled=record.get("scheduled"), sent_bytes=record.get("tx_bytes"),
        receipts=receipts, receipts_per_event=multiplier or None,
        matched=record["interval"]["valid"] and not record["comparison_issues"],
        issues=interval["issues"] + record["comparison_issues"],
        metric_validity=validity,
    )
    for role in ("app", "service", "total"):
        row[f"{role}_cpu_s_min"] = rate(role, "cpu_s", "cpu")
        row[f"{role}_sql_min"] = rate(role, "db_statements", "sql_statements")
        row[f"{role}_sql_ms_min"] = rate(role, "db_execution_ms", "sql_execution_ms")
    # Cost per calibrated announce: receipts are log lines, and the tested
    # python arms emit 2 per announce while the kotlin arm emits 1, so dividing
    # by raw receipt lines would halve python's reported cost. The warmup
    # multiplier converts receipt lines to announces; cost per raw receipt
    # line is kept separately.
    row["total_cpu_s_per_event"] = (
        interval["cpu_s"]["total"] / announces if announces else None
    ) if validity["cpu"] and validity["events"] else None
    row["total_cpu_s_per_receipt"] = (
        interval["cpu_s"]["total"] / receipts if receipts else None
    ) if validity["cpu"] and validity["events"] else None
    for role in ("app", "service"):
        row[f"{role}_storage_mib_min"] = writes(role, "write_bytes", "io_storage")
        row[f"{role}_logical_mib_min"] = writes(role, "wchar", "io_logical")
    storage_parts = [row[f"{role}_storage_mib_min"] for role in ("app", "service")]
    logical_parts = [row[f"{role}_logical_mib_min"] for role in ("app", "service")]
    row["storage_mib_min"] = (
        sum(storage_parts) if all(part is not None for part in storage_parts) else None
    )
    row["logical_mib_min"] = (
        sum(logical_parts) if all(part is not None for part in logical_parts) else None
    )
    row["log_lines"] = shape.get("lines")
    row["log_bytes"] = shape.get("bytes")
    row["log_bytes_per_min"] = (
        shape["bytes"] * 60 / elapsed
        if shape.get("bytes") is not None and elapsed_ok()
        else None
    )
    severity = shape.get("by_severity") or {}
    bytes_severity = shape.get("bytes_by_severity") or {}
    category = shape.get("by_category") or {}
    bytes_category = shape.get("bytes_by_category") or {}
    row["log_severity"] = shape.get("by_severity")
    row["log_bytes_severity"] = shape.get("bytes_by_severity")
    row["log_category"] = shape.get("by_category")
    row["log_bytes_category"] = shape.get("bytes_by_category")
    # Flat columns exported in the CSV; dict fields stay excluded from CSV rows.
    for level in "VDIWEF":
        row[f"log_lines_{level}"] = severity.get(level)
        row[f"log_bytes_{level}"] = bytes_severity.get(level)
    for log_cat in ("columba", "selinux_audit", "other"):
        row[f"log_lines_{log_cat}"] = category.get(log_cat)
        row[f"log_bytes_{log_cat}"] = bytes_category.get(log_cat)
    row["gc_lines"] = shape.get("gc_lines")
    row["markers"] = counts if validity["events"] else None
    return row


def spread(values: list) -> dict:
    usable = [v for v in values if v is not None]
    if not usable:
        return {"n": 0, "median": None, "low": None, "high": None, "insufficient": True}
    return {"n": len(usable), "median": median(usable),
            "low": min(usable), "high": max(usable)}


def group_stats(rows: list[dict], mode: str, arm: str) -> dict:
    all_rows = [r for r in rows if r["arm"] == arm and r["mode"] == mode]
    group = [r for r in all_rows if r.get("matched")]
    stats: dict[str, Any] = {"n": len(group), "errors": len(all_rows) - len(group)}
    if not group:
        stats["insufficient"] = True
        return stats
    keys = [
        k for k in group[0]
        if k.endswith(("_min", "_per_event", "_per_receipt", "_lines", "_bytes_per_min"))
    ]
    stats.update({k: spread([r.get(k) for r in group]) for k in keys})
    for level in "VDIWEF":
        line_values = [r.get(f"log_lines_{level}") for r in group]
        byte_values = [r.get(f"log_bytes_{level}") for r in group]
        stats[f"log_lines_{level}"] = spread(line_values)
        stats[f"log_bytes_{level}"] = spread(byte_values)
    log_severity = {}
    bytes_severity = {}
    for level in "VDIWEF":
        log_severity[level] = spread([ (r.get("log_severity") or {}).get(level) for r in group ])
        bytes_severity[level] = spread([
            (r.get("log_bytes_severity") or {}).get(level) for r in group
        ])
    stats["log_severity"] = log_severity
    stats["log_bytes_severity"] = bytes_severity
    log_category = {}
    log_bytes_category = {}
    for log_cat in ("columba", "selinux_audit", "other"):
        log_category[log_cat] = spread([
            (r.get("log_category") or {}).get(log_cat) for r in group
        ])
        log_bytes_category[log_cat] = spread([
            (r.get("log_bytes_category") or {}).get(log_cat) for r in group
        ])
        stats[f"log_lines_{log_cat}"] = log_category[log_cat]
        stats[f"log_bytes_{log_cat}"] = log_bytes_category[log_cat]
    stats["log_category"] = log_category
    stats["log_bytes_category"] = log_bytes_category
    stats["log_bytes"] = spread([r.get("log_bytes") for r in group])
    stats["issues_seen"] = {}
    for r in group:
        for issue in r["issues"]:
            stats["issues_seen"][issue] = stats["issues_seen"].get(issue, 0) + 1
    # Quiet-subtracted CPU: pair each repeat with the matching quiet window so
    # idle CPU is not included in the workload cost; a missing pair is marked
    # insufficient rather than silently averaged over fewer repeats.
    quiet_by_repeat = {
        r["repeat"]: r for r in rows
        if r["arm"] == arm and r["mode"] == "quiet"
        and r.get("matched") and r.get("total_cpu_s_min") is not None
    }
    if mode != "quiet":
        paired_repeats = [
            r["repeat"] for r in group
            if r.get("total_cpu_s_min") is not None and r["repeat"] in quiet_by_repeat
        ]
        unpaired_repeats = sorted(
            {r["repeat"] for r in group} - set(quiet_by_repeat),
        )
        paired = [
            r["total_cpu_s_min"] - quiet_by_repeat[r["repeat"]]["total_cpu_s_min"]
            for r in group
            if r.get("total_cpu_s_min") is not None and r["repeat"] in quiet_by_repeat
        ]
        quiet_stats = {**spread(paired), "paired_repeats": sorted(paired_repeats),
                       "unpaired_repeats": unpaired_repeats}
        # A partial (missing or invalid quiet window) pairing cannot serve as a
        # full quiet-subtracted baseline; mark it insufficient explicitly.
        quiet_stats["insufficient"] = not paired or bool(unpaired_repeats)
        quiet_stats["quiet_pairs_incomplete"] = bool(unpaired_repeats)
        stats["total_cpu_s_min_quiet_subtracted"] = quiet_stats
    if len(group) < 3:
        stats["insufficient"] = len(group) < 3
    return stats


def expected_window_keys(index: dict) -> set[tuple[str, str, int]] | None:
    arms = index.get("arms") or []
    workloads = index.get("workloads")
    passes = index.get("passes")
    if not workloads or not isinstance(passes, int) or passes < 1:
        return None
    return {
        (arm, mode, repeat)
        for arm in arms
        for mode in workloads
        for repeat in range(1, passes + 1)
    }


def summarize(compact_rows: list[dict], index: dict, rows: list[dict]) -> dict:
    result: dict[str, dict] = {}
    arms = index["arms"]
    for arm in arms:
        result[arm] = {mode: group_stats(compact_rows, mode, arm) for mode in WORKLOADS}
        # Error counts cover both failed windows (raw error records) and
        # collected-but-invalid windows; metrics only use matched rows.
        result[arm]["meta"] = {
            "errors": sum(1 for r in rows if r["arm"] == arm and "error" in r)
            + sum(1 for r in compact_rows if r["arm"] == arm and not r["matched"]),
        }
    comparisons = {}
    if "noSentry-python-debug" in result and "noSentry-python-release" in result:
        gap = {}
        for mode in WORKLOADS:
            gap[mode] = {
                "debug_cpu_s_min": result["noSentry-python-debug"][mode].get("total_cpu_s_min"),
                "release_cpu_s_min": result["noSentry-python-release"][mode].get("total_cpu_s_min"),
                "debug_cpu_s_min_quiet_subtracted":
                    result["noSentry-python-debug"][mode].get(
                        "total_cpu_s_min_quiet_subtracted"),
                "release_cpu_s_min_quiet_subtracted":
                    result["noSentry-python-release"][mode].get(
                        "total_cpu_s_min_quiet_subtracted"),
            }
        comparisons["debug_vs_release"] = gap
    if "noSentry-python-release" in result and "sentry-python-release" in result:
        comparisons["release_vs_sentry"] = {
            mode: {
                "noSentry_cpu_s_min": result["noSentry-python-release"][mode].get("total_cpu_s_min"),
                "sentry_cpu_s_min": result["sentry-python-release"][mode].get("total_cpu_s_min"),
            } for mode in WORKLOADS
        }
    if "noSentry-kotlin-release" in result:
        comparisons["kotlin_context"] = {
            mode: result["noSentry-kotlin-release"][mode].get("total_cpu_s_min")
            for mode in WORKLOADS
        }
    observed = {(row["arm"], row["mode"], row["repeat"]) for row in compact_rows}
    expected = expected_window_keys(index)
    complete = expected is None or observed == expected
    run_valid = (
        bool(index.get("valid"))
        and bool(rows)
        and len(compact_rows) == len(rows)
        and all(row.get("matched") for row in compact_rows)
        and complete
    )
    return {"arms": result, "comparisons": comparisons,
            "run_valid": run_valid}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("out", type=Path)
    parser.add_argument("--csv", type=Path)
    args = parser.parse_args()
    rows, index, metadata = load_run(args.out)
    if not rows:
        print("no window records found", file=sys.stderr)
        return 1
    compact_rows = [compact(r) for r in rows if "error" not in r]
    # Failed windows stay in `rows` so per-arm error counts and issues are
    # real; only metric medians exclude them via group_stats.
    summary = summarize(compact_rows, index, rows)
    print(json.dumps(summary, indent=2, sort_keys=False))
    if args.csv:
        fields = sorted({k for row in compact_rows for k in row} - {"metric_validity", "log_severity", "markers", "issues", "log_bytes_severity", "log_category", "log_bytes_category"})
        with args.csv.open("w", newline="") as handle:
            writer = csv.DictWriter(handle, fieldnames=fields)
            writer.writeheader()
            for row in compact_rows:
                writer.writerow({k: row.get(k) for k in fields})
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
