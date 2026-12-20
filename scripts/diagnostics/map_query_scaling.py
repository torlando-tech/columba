#!/usr/bin/env python3
"""Report-only host SQLite work scaling for the map enrichment query.

Run from the repository root:
    python3 scripts/diagnostics/map_query_scaling.py

The diagnostic loads the literal ``getAnnouncesForLocationSenders`` @Query SQL
from AnnounceDao.kt and the latest exported data-module Room schema, builds a
temporary in-memory SQLite database, and compares:

  * the production query (``lower(a.destinationHash) IN ...``)
  * a bare destination-column variant (``a.destinationHash IN ...``)

It checks full result parity for 0 and 50 location senders while growing
unrelated announces. Destination keys are lowercase and sender lookups are
uppercase, matching the production storage assumption. Counts are SQLite
progress callbacks with interval 1, approximately SQLite virtual-machine
instructions; they are not CPU cycles or energy. This does not determine
whether the UI subscribes, and it does not fail on excessive scaling yet.
"""

from __future__ import annotations

import argparse
import re
import sqlite3
import sys
from pathlib import Path
from typing import Any

from kotlin_queries import QueryDeclaration, scan_declarations
from sqlite_support import (
    DiagnosticError,
    build_database,
    execute_with_work,
    find_latest_schema,
    query_plan,
)

DAO_PATH = Path("data/src/main/java/network/columba/app/data/db/dao/AnnounceDao.kt")
SCHEMA_DIR = Path("data/schemas/network.columba.app.data.db.ColumbaDatabase")
TARGET_METHOD = "getAnnouncesForLocationSenders"
FIXTURE_VERSION = "map-query-scaling-v1"
DEFAULT_SIZES = (1000, 10000, 40000)
DEFAULT_SENDERS = 50
CURRENT_CAP = 5_000_000

ANNOUNCE_COLUMNS = (
    "destinationHash, peerName, publicKey, appData, hops, lastSeenTimestamp, nodeType, "
    "receivingInterface, receivingInterfaceType, aspect, isFavorite, favoritedTimestamp, "
    "stampCost, stampCostFlexibility, peeringCost, propagationTransferLimitKb, computedIdentityHash"
)
PEER_ICON_COLUMNS = (
    "destinationHash, iconName, foregroundColor, backgroundColor, updatedTimestamp"
)
RECEIVED_LOCATION_COLUMNS = (
    "id, senderHash, latitude, longitude, accuracy, timestamp, expiresAt, receivedAt, "
    "approximateRadius, appearanceJson"
)


def find_target_query(root: Path) -> QueryDeclaration:
    dao_path = root / DAO_PATH
    if not dao_path.is_file():
        raise DiagnosticError(f"missing map DAO source: {DAO_PATH}")
    queries, gaps = scan_declarations(dao_path.read_text(encoding="utf-8"), str(DAO_PATH))
    for query in queries:
        if query.method == TARGET_METHOD:
            return query
    gap_text = "; ".join(f"{g.kind} at line {g.line}: {g.reason}" for g in gaps if g.line)
    detail = f" (recorded gaps: {gap_text})" if gap_text else ""
    raise DiagnosticError(
        f"literal @Query for {TARGET_METHOD} was not found in {DAO_PATH}{detail}"
    )


def bare_destination_sql(sql: str) -> tuple[str, bool]:
    """Replace lower(destinationHash) with the bare indexed column, if present."""
    rewritten = re.sub(
        r"lower\(\s*([A-Za-z_]\w*\.)?destinationHash\s*\)",
        lambda match: (match.group(1) or "") + "destinationHash",
        sql,
    )
    lowered = rewritten != sql
    return rewritten, lowered


def _sender_hash(index: int) -> str:
    return f"{index:04x}" + ("a0" * 14)


def _unrelated_hash(index: int) -> str:
    return f"{index:08x}" + ("b0" * 12)


def populate_fixture(
    connection: sqlite3.Connection,
    *,
    directory_size: int,
    sender_count: int,
    icons: bool = True,
) -> None:
    """Populate announces, peer_icons, and received_locations deterministically."""
    if sender_count > directory_size:
        raise DiagnosticError(
            f"sender count {sender_count} exceeds directory size {directory_size}"
        )
    sender_hashes = [_sender_hash(i) for i in range(sender_count)]
    announce_rows: list[tuple[Any, ...]] = []
    for i, hash_value in enumerate(sender_hashes):
        announce_rows.append(
            (
                hash_value,
                f"Sender {i}",
                bytes([i]) * 64,
                None,
                1,
                i + 1,
                "PEER",
                "tcp",
                "tcp",
                "lxmf.delivery",
                0,
                None,
                None,
                None,
                None,
                None,
                None,
            )
        )
    unrelated_count = directory_size - sender_count
    for i in range(unrelated_count):
        offset = i + sender_count
        announce_rows.append(
            (
                _unrelated_hash(i),
                f"Unrelated {i}",
                bytes([0x55]) * 64,
                None,
                1,
                offset + 1,
                "PEER",
                "tcp",
                "tcp",
                "lxmf.delivery",
                0,
                None,
                None,
                None,
                None,
                None,
                None,
            )
        )
    connection.executemany(
        f"INSERT INTO announces ({ANNOUNCE_COLUMNS}) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
        announce_rows,
    )
    if icons and sender_hashes:
        connection.executemany(
            f"INSERT INTO peer_icons ({PEER_ICON_COLUMNS}) VALUES (?,?,?,?,?)",
            [
                (hash_value, f"icon-{i}", f"#{i:02x}1111", f"#{i:02x}2222", i + 1)
                for i, hash_value in enumerate(sender_hashes)
            ],
        )
    if sender_hashes:
        connection.executemany(
            f"INSERT INTO received_locations ({RECEIVED_LOCATION_COLUMNS}) VALUES (?,?,?,?,?,?,?,?,?,?)",
            [
                # Exercise uppercase sender lookup against lowercase destination keys.
                (
                    f"location-{i}",
                    hash_value.upper(),
                    37.7749 + i * 0.01,
                    -122.4194 - i * 0.01,
                    1.0,
                    i + 1,
                    None,
                    i + 1,
                    0,
                    None,
                )
                for i, hash_value in enumerate(sender_hashes)
            ],
        )


def _canonical_rows(rows: list[tuple[Any, ...]] | None) -> list[tuple[Any, ...]] | None:
    if rows is None:
        return None
    return sorted(rows, key=lambda row: (str(row[0]), tuple(str(v) for v in row[1:])))


def probe(
    schema_directory: dict[str, Any],
    sql: str,
    *,
    directory_size: int,
    sender_count: int,
    interval: int = 1,
    cap: int = CURRENT_CAP,
) -> tuple[int, list[tuple[Any, ...]], list[str]]:
    connection = build_database(schema_directory)
    try:
        populate_fixture(
            connection,
            directory_size=directory_size,
            sender_count=sender_count,
        )
        connection.execute("PRAGMA query_only = ON")
        result = execute_with_work(
            connection,
            sql,
            {},
            interval=interval,
            cap=cap,
        )
        if result.capped or result.rows is None:
            raise DiagnosticError(f"probe capped at {cap} callbacks for size {directory_size}")
        params: dict[str, Any] = {}
        plan = query_plan(connection, sql, params)
        return result.callbacks, result.rows, plan
    finally:
        connection.close()


def diagnose(
    root: Path,
    sizes: tuple[int, ...] = DEFAULT_SIZES,
    senders: int = DEFAULT_SENDERS,
) -> dict[str, Any]:
    query = find_target_query(root)
    schema_version, schema_database = find_latest_schema(root / SCHEMA_DIR)
    bare_sql, has_lowered = bare_destination_sql(query.sql)

    # Correctness: 0 senders must produce no rows at every directory size; 50
    # senders must match all sender rows including name, key, and icon under
    # uppercase sender lookup.
    zero_sender_checks: list[dict[str, Any]] = []
    for size in sizes:
        zero_work, zero_rows, zero_plan = probe(
            schema_database,
            query.sql,
            directory_size=size,
            sender_count=0,
        )
        zero_bare_work, zero_bare_rows, zero_bare_plan = probe(
            schema_database,
            bare_sql,
            directory_size=size,
            sender_count=0,
        )
        if zero_rows != zero_bare_rows or len(zero_rows) != 0:
            raise DiagnosticError(
                f"correctness check failed for zero senders at size {size}: "
                f"current returned {len(zero_rows)} rows, bare returned {len(zero_bare_rows)}"
            )
        zero_sender_checks.append(
            {
                "size": size,
                "current_work": zero_work,
                "bare_work": zero_bare_work,
                "current_rows": len(zero_rows),
                "bare_rows": len(zero_bare_rows),
                "current_plan": zero_plan,
                "bare_plan": zero_bare_plan,
            }
        )

    rows_by_size: list[dict[str, Any]] = []
    for size in sizes:
        if senders > size:
            raise DiagnosticError(f"requested sender count {senders} exceeds size {size}")
        current_work, current_rows, current_plan = probe(
            schema_database,
            query.sql,
            directory_size=size,
            sender_count=senders,
        )
        bare_work, bare_rows, bare_plan = probe(
            schema_database,
            bare_sql,
            directory_size=size,
            sender_count=senders,
        )
        if _canonical_rows(current_rows) != _canonical_rows(bare_rows):
            raise DiagnosticError(
                f"correctness check failed at directory size {size}: "
                f"current rows={len(current_rows)}, bare rows={len(bare_rows)}"
            )
        if len(current_rows) != senders:
            raise DiagnosticError(
                f"correctness check failed at directory size {size}: "
                f"expected {senders} sender rows, got {len(current_rows)}"
            )
        rows_by_size.append(
            {
                "size": size,
                "senders": senders,
                "current_work": current_work,
                "bare_work": bare_work,
                "current_rows": len(current_rows),
                "bare_rows": len(bare_rows),
                "current_plan": current_plan,
                "bare_plan": bare_plan,
            }
        )

    return {
        "sqlite_version": sqlite3.sqlite_version,
        "schema_version": schema_version,
        "fixture_version": FIXTURE_VERSION,
        "dao": str(DAO_PATH),
        "method": query.method,
        "line": query.line,
        "current_sql": query.sql,
        "bare_sql": bare_sql,
        "lowered_destination": has_lowered,
        "senders": senders,
        "zero_sender_checks": zero_sender_checks,
        "sizes": rows_by_size,
    }


def format_report(result: dict[str, Any]) -> str:
    lines = [
        "## Map query scaling diagnostic (report-only)",
        "",
        f"Host SQLite {result['sqlite_version']} · schema {result['schema_version']} · "
        f"fixture {result['fixture_version']}",
        f"Query: `{result['dao']}:{result['line']}` `{result['method']}`",
        "",
        "Directory size | Senders | Current query work | Bare destination column work "
        "| Current rows | Bare rows",
        "---:|---:|---:|---:|---:|---:",
    ]
    for row in result["sizes"]:
        lines.append(
            f"{row['size']:,} | {row['senders']} | {row['current_work']:,} "
            f"| {row['bare_work']:,} | {row['current_rows']} | {row['bare_rows']}"
        )
    lines.extend(
        [
            "",
            "Zero-sender correctness checks (0 rows for current and bare):",
            *[
                f"  {check['size']:,}: current={check['current_work']:,} work, "
                f"bare={check['bare_work']:,} work"
                for check in result["zero_sender_checks"]
            ],
            "",
            "Counts are progress callbacks with interval 1, approximating SQLite "
            "virtual-machine instructions (not CPU cycles or energy).",
            "Fixture: lowercase destination keys, uppercase received-location sender "
            "lookup, 50 sender rows with icons, growing unrelated announce rows.",
        ],
    )
    if not result["lowered_destination"]:
        lines.append(
            "Note: the current query already uses a bare destination column; the "
            "comparison query is identical."
        )
    lines.append("")
    lines.append("Query plan diagnostics (EXPLAIN QUERY PLAN):")
    lines.append(f"  current: {' -> '.join(result['zero_sender_checks'][0]['current_plan']) or '(none)'}")
    lines.append(f"  bare:    {' -> '.join(result['zero_sender_checks'][0]['bare_plan']) or '(none)'}")
    lines.append("  For the largest directory:")
    largest = result["sizes"][-1]
    lines.append(f"    current: {' -> '.join(largest['current_plan']) or '(none)'}")
    lines.append(f"    bare:    {' -> '.join(largest['bare_plan']) or '(none)'}")
    lines.append("")
    lines.append("Report-only: excessive scaling is printed but does not fail yet.")
    return "\n".join(lines)


def parse_sizes(value: str) -> tuple[int, ...]:
    try:
        sizes = tuple(int(part.strip()) for part in value.split(",") if part.strip())
    except ValueError as exc:
        raise argparse.ArgumentTypeError("sizes must be comma-separated integers") from exc
    if not sizes or any(size <= 0 for size in sizes):
        raise argparse.ArgumentTypeError("sizes must be positive integers")
    return sizes


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", default=".", help="repository root (default: current directory)")
    parser.add_argument(
        "--sizes",
        default=",".join(str(size) for size in DEFAULT_SIZES),
        type=parse_sizes,
        help="comma-separated directory sizes",
    )
    parser.add_argument("--senders", type=int, default=DEFAULT_SENDERS, help="fixed sender rows")
    args = parser.parse_args(argv)
    try:
        result = diagnose(Path(args.root), sizes=args.sizes, senders=args.senders)
    except DiagnosticError as exc:
        print(f"map_query_scaling: {exc}", file=sys.stderr)
        return 2
    except sqlite3.Error as exc:
        print(f"map_query_scaling: SQLite failure: {exc}", file=sys.stderr)
        return 2
    print(format_report(result))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
