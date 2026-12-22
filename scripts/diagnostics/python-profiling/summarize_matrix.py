"""Export compact, shareable aggregates, excluding phone paths and raw metadata."""
import argparse
import json
from pathlib import Path
from statistics import median

from lab_matrix import ARMS, PACKAGE


def compact(record):
    it = record["interval"]
    counts = record["logs"]["counts"]
    valid = it["validity"]
    elapsed = it["elapsed_s"]
    def rate(role, field, key):
        return it[field][role] * 60 / elapsed if valid[key] else None

    def writes(field, key):
        if not valid[key]:
            return None
        return sum(it["io_s"][role][field] for role in ("app", "service")) * 60 / elapsed / 1048576

    row = dict(arm=record["arm"], repeat=record["repeat"], seconds=elapsed,
               boundary_skew_s=it["snapshot_skew_s"], requested_s=record["requested_duration_s"],
               sent=record["scheduled"], sent_bytes=record["tx_bytes"],
               schedule=record["schedule_digest"],
               receipts=counts.get("incoming_processing") if valid["events"] else None,
               markers=counts if valid["events"] else None, display=record["display_start"],
               metric_validity=valid, issues=it["issues"] + record["comparison_issues"],
               matched=it["valid"] and not record["comparison_issues"],
               storage_mib_min=writes("write_bytes", "io_storage"),
               logical_mib_min=writes("wchar", "io_logical"))
    for role in ("app", "service"):
        row[role + "_storage_mib_min"] = (it["io_s"][role]["write_bytes"] * 60 / elapsed / 1048576
                                          if valid["io_storage"] else None)
    for role in ("app", "service", "total"):
        row[role + "_cpu_s_min"] = rate(role, "cpu_s", "cpu")
        row[role + "_sql_min"] = rate(role, "db_statements", "sql_statements")
        row[role + "_sql_ms_min"] = rate(role, "db_execution_ms", "sql_execution_ms")
    return row


def spread(values):
    return dict(n=len(values), median=median(values), low=min(values), high=max(values))


def summarize(rows):
    # Subtract each round's matched quiet rate. Never divide a busy run by
    # scheduled events when the app may have received a different number.
    quiet = {r["repeat"]: r for r in rows if r["arm"] == "quiet" and r["matched"]}
    result = {}
    for arm in ARMS:
        group = [r for r in rows if r["arm"] == arm and r["matched"]]
        if not group:
            result[arm] = {"n": 0, "insufficient": True}
            continue
        stats = {k: spread([r[k] for r in group]) for k in group[0]
                 if k.endswith("_min") and all(r[k] is not None for r in group)}
        pairs = [(r, quiet[r["repeat"]]) for r in group if r["receipts"] and r["repeat"] in quiet
                 and r["display"] == quiet[r["repeat"]]["display"]]
        if pairs:
            for key in list(stats):
                if any(q[key] is None for _, q in pairs):
                    continue
                output = key.removesuffix("_min").replace("cpu_s", "cpu_ms") + "_per_receipt"
                factor = 1000 if "cpu_s" in key else 1
                stats[output] = spread([(r[key] - q[key]) * r["seconds"] * factor / (60 * r["receipts"])
                                        for r, q in pairs])
        stats.update(n=len(group), matched_pairs=len(pairs),
                     insufficient=len(group) < 3 or (arm != "quiet" and len(pairs) < 3))
        result[arm] = stats
    return result


def export(root):
    meta = json.loads((root / "metadata.json").read_text())
    device = meta["device"]
    if device["package"]["name"] != PACKAGE:
        raise ValueError("Expected the dedicated lab package")
    rows = [compact(json.loads(p.read_text())) for p in sorted(root.glob("[0-9]*-*.json"))]
    if not rows:
        raise ValueError("No lab windows")
    return dict(seed=meta["seed"], fixture=meta["fixture"], apk=device["installed_apk_provenance"]["sha256"],
                version=device["package"]["version_name"], device=device["device"]["model"],
                android=device["device"]["os_release"], pins=meta["versions"]["pins"],
                windows=rows, summary=summarize(rows))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    print(json.dumps(export(parser.parse_args().directory), indent=2))
