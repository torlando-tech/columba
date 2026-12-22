#!/usr/bin/env python3
"""Report-only Room query regression review across two git revisions.

Usage from the repository root:
    python3 scripts/diagnostics/room_query_review.py <base-revision> <head-revision>
    python3 scripts/diagnostics/room_query_review.py HEAD HEAD
    python3 scripts/diagnostics/room_query_review.py <base> <head> --json

The review reads literal @Query SQL from data-module DAO sources at each
revision and the latest exported ColumbaDatabase Room schema. It runs legacy
SELECT-only smoke probes and profile-aware scenarios against temporary
host-SQLite databases populated by deterministic synthetic fixture families.
The profile pass also measures planner-statistics plans and disposable write
snapshots, evaluates reviewed budget policies with exceptions, and reports
plan changes and budget outliers as report-only warnings. The parser does not
cover the app interface database, Python, @RawQuery, generated operations, or
dynamic SQL. Those gaps are reported explicitly.

Exit codes: 0 when a report is produced (default report-only), 2 for missing
inputs/tool failures, 1 with --strict when findings or new gaps exist.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sqlite3
import subprocess
import sys
import tempfile
from dataclasses import dataclass
from datetime import date
from pathlib import Path
from typing import Any

from kotlin_queries import (
    GapDeclaration,
    QueryDeclaration,
    normalize_sql_whitespace,
    scan_declarations,
)
from query_budgets import (
    apply_exceptions,
    budget_warnings_for_profile,
    classify_exceptions,
    current_engine,
    load_manifest,
    measure_read_scenario,
    measure_write_scenario,
)
from query_fixtures import (
    FIXTURE_FAMILIES,
    FIXTURE_SIZES as SHARED_FIXTURE_SIZES,
    FIXTURE_VERSION as SHARED_FIXTURE_VERSION,
    WRITE_FIXTURE_SIZE,
    populate_fixture,
)
from query_profiles import Profile, infer_profile, plan_scenarios
from sqlite_support import (
    DiagnosticError,
    WorkProbe,
    build_database,
    execute_with_work,
    query_plan,
)

MODULE = "data"
DAO_PREFIX = "data/src/main/java/"
SCHEMA_PREFIX = "data/schemas/network.columba.app.data.db.ColumbaDatabase/"
DATABASE_SOURCE = "data/src/main/java/network/columba/app/data/db/ColumbaDatabase.kt"
FIXTURE_SIZES = SHARED_FIXTURE_SIZES
MATCHING_ROWS = 10
PROGRESS_INTERVAL = 100
PROBE_CAP = 20_000
FIXTURE_VERSION = SHARED_FIXTURE_VERSION

# Initial hypothesis thresholds from the guardrails plan, expressed as progress
# callbacks: 10,000 extra VM instructions = 100 callbacks at interval 100.
HIGH_WORK_DELTA_CALLBACKS = 100
HIGH_WORK_RATIO = 3.0

LIST_VALUES = {
    "nodetype": "PEER",
    "nodetypes": "PEER",
    "interfacetype": "tcp",
    "interfacetypes": "tcp",
}
KNOWN_PARAMS = {
    "sinceTimestamp": 1,
    "sinceHash": "",
    "query": "",
    "nodeTypeCount": 0,
    "interfaceTypeCount": 0,
}


@dataclass(frozen=True)
class RevisionInfo:
    requested: str
    resolved: str
    files: tuple[str, ...]


@dataclass(frozen=True)
class SchemaInfo:
    version: int
    database: dict[str, Any]
    fingerprint: str
    database_source_fingerprint: str
    source_changed_note: str | None


@dataclass
class Finding:
    kind: str
    dao: str
    signature: str
    method: str
    line: int | None
    base: dict[str, Any] | None
    head: dict[str, Any] | None
    callers: list[str]
    reproduce: str
    high_work: bool
    plan_changed: bool
    notes: list[str]
    profile: dict[str, Any] | None = None
    budget: dict[str, Any] | None = None


class Repository:
    def __init__(self, root: Path) -> None:
        self.root = root
        self._show_cache: dict[tuple[str, str], str] = {}

    def resolve(self, revision: str) -> RevisionInfo:
        resolved = self._git(
            ["rev-parse", "--verify", f"{revision}^{{commit}}"],
            error=f"unknown git revision {revision!r}",
        ).strip()
        files = tuple(
            self._git(["ls-tree", "-r", "--name-only", resolved]).splitlines()
        )
        return RevisionInfo(requested=revision, resolved=resolved, files=files)

    def show(self, revision: str, path: str) -> str:
        cache_key = (revision, path)
        cached = self._show_cache.get(cache_key)
        if cached is not None:
            return cached
        text = self._git(
            ["show", f"{revision}:{path}"],
            error=f"missing file {path} at revision {revision}",
        )
        self._show_cache[cache_key] = text
        return text

    def _git(self, args: list[str], *, error: str | None = None) -> str:
        completed = subprocess.run(
            ["git", "-C", str(self.root), *args],
            capture_output=True,
            text=True,
            check=False,
        )
        if completed.returncode != 0:
            detail = (completed.stderr or completed.stdout).strip()
            message = error or f"git command failed: git {' '.join(args)}"
            raise DiagnosticError(f"{message}: {detail}")
        return completed.stdout

    def callers(self, revision: str, method: str) -> list[str]:
        completed = subprocess.run(
            [
                "git",
                "-C",
                str(self.root),
                "grep",
                "-n",
                "-E",
                "-e",
                rf"\b{re.escape(method)}\s*\(",
                revision,
                "--",
                "*.kt",
            ],
            capture_output=True,
            text=True,
            check=False,
        )
        results: list[str] = []
        for line in completed.stdout.splitlines():
            # With a revision argument git prefixes each line with <rev>:.
            parts = line.split(":", 3)
            if len(parts) < 4:
                continue
            path, line_number, snippet = parts[1], parts[2], parts[3]
            if re.search(rf"\bfun\s+{re.escape(method)}\s*\(", snippet):
                continue
            results.append(f"{path}:{line_number}")
            if len(results) >= 8:
                break
        return results


def load_schema(repository: Repository, revision: RevisionInfo) -> SchemaInfo:
    schema_files = [
        path
        for path in revision.files
        if path.startswith(SCHEMA_PREFIX) and path.endswith(".json")
    ]
    versioned = [
        (int(Path(path).stem), path)
        for path in schema_files
        if Path(path).stem.isdigit()
    ]
    if not versioned:
        raise DiagnosticError(f"no exported Room schema JSON under {SCHEMA_PREFIX} at {revision.resolved}")
    file_version, latest_path = max(versioned)
    try:
        document = json.loads(repository.show(revision.resolved, latest_path))
    except json.JSONDecodeError as exc:
        raise DiagnosticError(f"invalid schema JSON {latest_path} at {revision.resolved}: {exc}") from exc
    database = document.get("database")
    if not isinstance(database, dict) or not isinstance(database.get("entities"), list):
        raise DiagnosticError(f"schema {latest_path} has no database.entities at {revision.resolved}")
    if database.get("version") != file_version:
        raise DiagnosticError(
            f"schema {latest_path} advertises version {database.get('version')!r}, not {file_version}"
        )

    database_source = repository.show(revision.resolved, DATABASE_SOURCE)
    annotation_start = database_source.find("@Database")
    if annotation_start < 0:
        raise DiagnosticError(f"@Database annotation missing in {DATABASE_SOURCE} at {revision.resolved}")
    annotation = database_source[annotation_start : annotation_start + 4000]
    version_match = re.search(r"\bversion\s*=\s*(\d+)", annotation)
    if not version_match:
        raise DiagnosticError(
            f"cannot find @Database(version = N) in {DATABASE_SOURCE} at {revision.resolved}"
        )
    declared_version = int(version_match.group(1))
    if declared_version != file_version:
        raise DiagnosticError(
            f"exported latest schema v{file_version} does not match "
            f"@Database(version = {declared_version}) at {revision.resolved}"
        )
    source_fingerprint = hashlib.sha256(database_source.encode("utf-8")).hexdigest()
    return SchemaInfo(
        version=file_version,
        database=database,
        fingerprint=schema_fingerprint(database),
        database_source_fingerprint=source_fingerprint,
        source_changed_note=None,
    )


def _normalize_sql(sql: str) -> str:
    return normalize_sql_whitespace(sql)


def schema_fingerprint(database: dict[str, Any]) -> str:
    canonical: list[dict[str, Any]] = []
    for entity in sorted(database["entities"], key=lambda item: str(item.get("tableName", ""))):
        indices = [
            {
                "name": index.get("name"),
                "unique": bool(index.get("unique", False)),
                "createSql": _normalize_sql(str(index.get("createSql", ""))),
            }
            for index in sorted(
                entity.get("indices", []),
                key=lambda item: str(item.get("name", "")),
            )
        ]
        canonical.append(
            {
                "tableName": entity.get("tableName"),
                "createSql": _normalize_sql(str(entity.get("createSql", ""))),
                "indices": indices,
            }
        )
    views = [
        {
            "viewName": view.get("viewName"),
            "createSql": _normalize_sql(str(view.get("createSql", ""))),
        }
        for view in sorted(
            database.get("views", []),
            key=lambda item: str(item.get("viewName", "")),
        )
    ]
    payload = {
        "version": database.get("version"),
        "setupQueries": [_normalize_sql(str(query)) for query in database.get("setupQueries", [])],
        "entities": canonical,
        "views": views,
    }
    return hashlib.sha256(json.dumps(payload, sort_keys=True).encode("utf-8")).hexdigest()


def describe_schema_changes(base: SchemaInfo, head: SchemaInfo) -> list[str]:
    changes: list[str] = []
    if base.version != head.version:
        changes.append(f"schema version {base.version} -> {head.version}")
    base_entities = {
        str(entity.get("tableName")): entity for entity in base.database["entities"]
    }
    head_entities = {
        str(entity.get("tableName")): entity for entity in head.database["entities"]
    }
    for table in sorted(set(base_entities) - set(head_entities)):
        changes.append(f"table removed: {table}")
    for table in sorted(set(head_entities) - set(base_entities)):
        changes.append(f"table added: {table}")
    for table in sorted(set(base_entities) & set(head_entities)):
        old = base_entities[table]
        new = head_entities[table]
        if _normalize_sql(str(old.get("createSql", ""))) != _normalize_sql(
            str(new.get("createSql", ""))
        ):
            changes.append(f"table definition changed: {table}")
        old_indices = {
            str(index.get("name")): _normalize_sql(str(index.get("createSql", "")))
            for index in old.get("indices", [])
        }
        new_indices = {
            str(index.get("name")): _normalize_sql(str(index.get("createSql", "")))
            for index in new.get("indices", [])
        }
        for name in sorted(set(old_indices) - set(new_indices)):
            changes.append(f"index removed: {table}.{name}")
        for name in sorted(set(new_indices) - set(old_indices)):
            changes.append(f"index added: {table}.{name}")
        for name in sorted(set(old_indices) & set(new_indices)):
            if old_indices[name] != new_indices[name]:
                changes.append(f"index changed: {table}.{name}")
    base_views = {
        str(view.get("viewName")): _normalize_sql(str(view.get("createSql", "")))
        for view in base.database.get("views", [])
    }
    head_views = {
        str(view.get("viewName")): _normalize_sql(str(view.get("createSql", "")))
        for view in head.database.get("views", [])
    }
    for name in sorted(set(base_views) - set(head_views)):
        changes.append(f"view removed: {name}")
    for name in sorted(set(head_views) - set(base_views)):
        changes.append(f"view added: {name}")
    for name in sorted(set(base_views) & set(head_views)):
        if base_views[name] != head_views[name]:
            changes.append(f"view changed: {name}")
    if base.database_source_fingerprint != head.database_source_fingerprint:
        changes.append(f"{DATABASE_SOURCE} changed")
    return changes


def load_declarations(
    repository: Repository,
    revision: RevisionInfo,
) -> tuple[dict[tuple[str, str, str], QueryDeclaration], list[GapDeclaration]]:
    queries: dict[tuple[str, str, str], QueryDeclaration] = {}
    gaps: list[GapDeclaration] = []
    for path in revision.files:
        if not path.startswith(DAO_PREFIX) or not path.endswith(".kt"):
            continue
        source = repository.show(revision.resolved, path)
        if "@Dao" not in source:
            continue
        declarations, file_gaps = scan_declarations(source, path)
        gaps.extend(file_gaps)
        for declaration in declarations:
            key = (MODULE, declaration.dao, declaration.signature)
            if key in queries:
                gaps.append(
                    GapDeclaration(
                        dao=declaration.dao,
                        method=declaration.method,
                        signature=declaration.signature,
                        line=declaration.line,
                        kind="duplicate_identity",
                        reason="duplicate module/DAO/signature key; later declaration ignored",
                    )
                )
                continue
            queries[key] = declaration
    return queries, gaps


def gap_identity(gap: GapDeclaration) -> tuple[str, str, str, str]:
    signature = gap.signature or gap.method or f"line:{gap.line}"
    return (MODULE, gap.dao, signature, gap.kind)


def mask_sql_literals(sql: str) -> str:
    """Blank single-quoted SQL literals before scanning parameter placeholders."""
    out: list[str] = []
    i = 0
    while i < len(sql):
        if sql[i] != "'":
            out.append(sql[i])
            i += 1
            continue
        out.append("''")
        i += 1
        while i < len(sql):
            if sql[i] == "'":
                if i + 1 < len(sql) and sql[i + 1] == "'":
                    i += 2
                    continue
                i += 1
                break
            i += 1
    return "".join(out)


def list_parameter_names(masked_sql: str) -> set[str]:
    names: set[str] = set()
    for match in re.finditer(r"\bIN\s*\(([^()]*)\)", masked_sql, re.IGNORECASE):
        group = match.group(1)
        if "select" in group.lower():
            continue
        names.update(re.findall(r":([A-Za-z_]\w*)", group))
    return names


def synthetic_parameters(sql: str) -> dict[str, Any]:
    masked = mask_sql_literals(sql)
    names = sorted(set(re.findall(r":([A-Za-z_]\w*)", masked)))
    list_params = list_parameter_names(masked)
    params: dict[str, Any] = {}
    for name in names:
        lowered = name.lower()
        if name in list_params:
            value: Any = LIST_VALUES.get(lowered, "")
        elif name in KNOWN_PARAMS:
            value = KNOWN_PARAMS[name]
        elif lowered.endswith("count"):
            value = 0
        elif lowered in ("limit", "offset"):
            value = 0
        else:
            # Synthetic zero for unfamiliar parameters (smoke-test limitation).
            value = 0
        params[name] = value
    return params


def is_select(sql: str) -> bool:
    normalized = _normalize_sql(mask_sql_literals(sql)).lstrip(";").upper()
    return normalized.startswith("SELECT") or normalized.startswith("WITH")


class FixtureCache:
    """Populated synthetic databases keyed by schema, size and planner pass.

    Each probe opens a fresh read-only connection to avoid warm-state work
    variance between base and head comparisons. Write probes copy analyzed or
    unanalyzed snapshots into disposable directories before mutating them.
    """

    def __init__(self) -> None:
        self._directory = tempfile.TemporaryDirectory()
        self._paths: dict[tuple[str, int, bool], Path] = {}

    def path(self, schema: SchemaInfo, size: int, analyze: bool = False) -> Path:
        key = (schema.fingerprint, size, analyze)
        path = self._paths.get(key)
        if path is None:
            path = Path(self._directory.name) / f"fixture-{len(self._paths)}.sqlite"
            writer = build_database(schema.database, path=path)
            try:
                populate_fixture(writer, size, analyze=analyze)
                writer.commit()
            finally:
                writer.close()
            self._paths[key] = path
        return path

    def connection(
        self, schema: SchemaInfo, size: int, analyze: bool = False
    ) -> sqlite3.Connection:
        path = self.path(schema, size, analyze=analyze)
        connection = sqlite3.connect(f"{path.as_uri()}?mode=ro", uri=True)
        connection.execute("PRAGMA query_only = ON")
        return connection

    def close(self) -> None:
        self._paths.clear()
        self._directory.cleanup()


def probe_query(
    sql: str,
    schema: SchemaInfo,
    size: int,
    fixtures: FixtureCache,
) -> dict[str, Any]:
    params = synthetic_parameters(sql)
    if not is_select(sql):
        return {
            "executed": False,
            "reason": "non-SELECT SQL is inventoried but not executed",
            "callbacks": None,
            "rows": None,
            "capped": False,
            "plan": None,
        }
    connection = fixtures.connection(schema, size)
    try:
        try:
            plan = query_plan(connection, sql, params)
        except sqlite3.Error as exc:
            return {
                "executed": False,
                "reason": f"EXPLAIN QUERY PLAN failed: {exc}",
                "callbacks": None,
                "rows": None,
                "capped": False,
                "plan": None,
            }
        try:
            result: WorkProbe = execute_with_work(
                connection,
                sql,
                params,
                interval=PROGRESS_INTERVAL,
                cap=PROBE_CAP,
            )
        except sqlite3.Error as exc:
            return {
                "executed": False,
                "reason": f"probe execution failed: {exc}",
                "callbacks": None,
                "rows": None,
                "capped": False,
                "plan": plan,
            }
        return {
            "executed": True,
            "reason": None,
            "callbacks": result.callbacks,
            "rows": result.row_count,
            "capped": result.capped,
            "plan": plan,
        }
    finally:
        connection.close()


def probe_both(
    base_sql: str | None,
    head_sql: str,
    base_schema: SchemaInfo,
    head_schema: SchemaInfo,
    fixtures: FixtureCache,
) -> tuple[dict[str, Any] | None, dict[str, Any]]:
    head = {str(size): probe_query(head_sql, head_schema, size, fixtures) for size in FIXTURE_SIZES}
    if base_sql is None:
        return None, head
    base = {str(size): probe_query(base_sql, base_schema, size, fixtures) for size in FIXTURE_SIZES}
    return base, head


def _callbacks(probe_map: dict[str, Any], size: int) -> int | None:
    probe = probe_map.get(str(size))
    if not probe or not probe.get("executed"):
        return None
    value = probe.get("callbacks")
    return int(value) if value is not None else None


def _is_high_work(base: dict[str, Any] | None, head: dict[str, Any]) -> bool:
    head_callbacks = _callbacks(head, FIXTURE_SIZES[-1])
    if head_callbacks is None or head_callbacks < HIGH_WORK_DELTA_CALLBACKS:
        return False
    if base is None:
        return True
    base_callbacks = _callbacks(base, FIXTURE_SIZES[-1])
    if base_callbacks is None:
        return False
    if base_callbacks <= 0:
        return True
    return (head_callbacks / base_callbacks) >= HIGH_WORK_RATIO


def _plan_changed(base: dict[str, Any] | None, head: dict[str, Any]) -> bool:
    if base is None:
        return False
    for size in FIXTURE_SIZES:
        base_probe = base.get(str(size))
        head_probe = head.get(str(size))
        if not base_probe or not head_probe:
            continue
        if base_probe.get("plan") != head_probe.get("plan"):
            return True
    return False


def _profile_metrics_changed(budget: dict[str, Any]) -> tuple[bool, bool]:
    base_scenarios = budget.get("base_scenarios")
    if not isinstance(base_scenarios, dict):
        return False, False
    changed = False
    plan_changed = False
    for pass_name, head_by_size in budget.get("scenarios", {}).items():
        base_by_size = base_scenarios.get(pass_name, {})
        for size_key, head_by_scenario in head_by_size.items():
            base_by_scenario = base_by_size.get(size_key, {})
            for scenario_name, head_metric in head_by_scenario.items():
                base_metric = base_by_scenario.get(scenario_name)
                if base_metric is None:
                    changed = True
                    continue
                if head_metric.get("plan") != base_metric.get("plan"):
                    plan_changed = True
                if head_metric != base_metric:
                    changed = True
    return changed, plan_changed


def _query_record(record: QueryDeclaration) -> dict[str, Any]:
    return {
        "module": MODULE,
        "dao": record.dao,
        "method": record.method,
        "signature": record.signature,
        "line": record.line,
        "sql": record.sql,
        "fingerprint": hashlib.sha256(record.fingerprint.encode("utf-8")).hexdigest(),
    }


def _gap_record(gap: GapDeclaration) -> dict[str, Any]:
    return {
        "module": MODULE,
        "dao": gap.dao,
        "method": gap.method,
        "signature": gap.signature,
        "line": gap.line,
        "kind": gap.kind,
        "reason": gap.reason,
    }


def _profile_record(profile: Profile) -> dict[str, Any]:
    return {
        "kind": profile.kind,
        "mode": profile.mode,
        "tables": list(profile.tables),
        "high_volume": profile.high_volume,
        "scalar": profile.scalar,
        "features": list(profile.features),
        "reason": profile.reason,
    }


def _measure_profile_metrics(
    record: QueryDeclaration,
    profile: Profile,
    schema: SchemaInfo,
    fixtures: FixtureCache,
    manifest: dict[str, Any],
) -> dict[str, dict[str, Any]]:
    metrics: dict[str, dict[str, Any]] = {"unanalyzed": {}, "planner_stats": {}}
    interval = int(manifest["progress_interval"])
    passes = (("unanalyzed", False), ("planner_stats", True))
    if profile.kind == "write":
        scenarios = plan_scenarios(
            record, profile, fixture_size=WRITE_FIXTURE_SIZE
        )
        cap = int(manifest["write_probe_cap_callbacks"])
        for pass_name, analyze in passes:
            snapshot = fixtures.path(schema, WRITE_FIXTURE_SIZE, analyze=analyze)
            scenario_metrics = {
                scenario.name: measure_write_scenario(
                    snapshot, record, scenario, interval=interval, cap=cap
                )
                for scenario in scenarios
            }
            metrics[pass_name] = {str(WRITE_FIXTURE_SIZE): scenario_metrics}
        return metrics
    scenarios_by_size = {
        size: plan_scenarios(record, profile, fixture_size=size)
        for size in FIXTURE_SIZES
    }
    cap = int(manifest["probe_cap_callbacks"])
    for pass_name, analyze in passes:
        by_size: dict[str, Any] = {}
        for size in FIXTURE_SIZES:
            scenarios = scenarios_by_size[size]
            connection = fixtures.connection(schema, size, analyze=analyze)
            try:
                by_size[str(size)] = {
                    scenario.name: measure_read_scenario(
                        connection, record, scenario, interval=interval, cap=cap
                    )
                    for scenario in scenarios
                }
            finally:
                connection.close()
        metrics[pass_name] = by_size
    return metrics


def _evaluate_profiles(
    head_record: QueryDeclaration,
    base_record: QueryDeclaration | None,
    head_schema: SchemaInfo,
    base_schema: SchemaInfo | None,
    fixtures: FixtureCache,
    manifest: dict[str, Any],
    today: date,
) -> tuple[dict[str, Any], dict[str, Any]]:
    head_profile = infer_profile(head_record)
    head_metrics = _measure_profile_metrics(
        head_record, head_profile, head_schema, fixtures, manifest
    )
    base_profile: Profile | None = None
    base_metrics: dict[str, dict[str, Any]] | None = None
    if base_record is not None and base_schema is not None:
        base_profile = infer_profile(base_record)
        base_metrics = _measure_profile_metrics(
            base_record, base_profile, base_schema, fixtures, manifest
        )
    warnings = budget_warnings_for_profile(
        head_profile,
        head_metrics,
        manifest=manifest,
        base_profile=base_profile,
        base_metrics=base_metrics,
    )
    warnings, applied, _ = apply_exceptions(
        manifest, head_record, warnings, today=today
    )
    budget = {
        "budget_key": (
            f"{head_profile.kind}:{head_profile.mode}|"
            f"{manifest['engine']}|{manifest['fixture_version']}"
        ),
        "manifest": {
            "engine": manifest["engine"],
            "fixture_version": manifest["fixture_version"],
        },
        "actual": {
            "engine": current_engine(),
            "fixture_version": FIXTURE_VERSION,
        },
        "base_profile": _profile_record(base_profile) if base_profile else None,
        "scenarios": head_metrics,
        "base_scenarios": base_metrics,
        "warnings": warnings,
        "exceptions_applied": applied,
    }
    return _profile_record(head_profile), budget


def review(
    root: Path,
    base_revision: str,
    head_revision: str,
    *,
    manifest_path: Path | None = None,
    today: date | None = None,
) -> dict[str, Any]:
    repository = Repository(root)
    base_info = repository.resolve(base_revision)
    head_info = repository.resolve(head_revision)
    base_schema = load_schema(repository, base_info)
    head_schema = load_schema(repository, head_info)
    schema_changes = describe_schema_changes(base_schema, head_schema)
    schema_changed = (
        base_schema.fingerprint != head_schema.fingerprint
        or base_schema.database_source_fingerprint != head_schema.database_source_fingerprint
    )

    base_queries, base_gaps = load_declarations(repository, base_info)
    head_queries, head_gaps = load_declarations(repository, head_info)

    base_keys = set(base_queries)
    head_keys = set(head_queries)
    changed_keys = sorted(
        key
        for key in base_keys & head_keys
        if base_queries[key].fingerprint != head_queries[key].fingerprint
    )
    unchanged_keys = sorted(
        key
        for key in base_keys & head_keys
        if base_queries[key].fingerprint == head_queries[key].fingerprint
    )
    raw_added_keys = sorted(head_keys - base_keys)
    raw_removed_keys = sorted(base_keys - head_keys)

    # A method rename that preserves SQL is reported as renamed, not as a new
    # high-work query. Match added keys against removed fingerprints one-to-one.
    removed_by_fingerprint: dict[str, list[tuple[str, str, str]]] = {}
    for key in raw_removed_keys:
        removed_by_fingerprint.setdefault(base_queries[key].fingerprint, []).append(key)
    moved_pairs: list[tuple[tuple[str, str, str], tuple[str, str, str]]] = []
    added_keys: list[tuple[str, str, str]] = []
    used_removed: set[tuple[str, str, str]] = set()
    for key in raw_added_keys:
        candidates = removed_by_fingerprint.get(head_queries[key].fingerprint, [])
        match = next((candidate for candidate in candidates if candidate not in used_removed), None)
        if match is not None:
            used_removed.add(match)
            moved_pairs.append((match, key))
        else:
            added_keys.append(key)
    removed_keys = [key for key in raw_removed_keys if key not in used_removed]
    manifest = load_manifest(manifest_path)
    review_today = today or date.today()
    _, expired_exceptions = classify_exceptions(manifest, review_today)

    fixtures = FixtureCache()
    findings: list[Finding] = []
    try:
        # Changed queries
        for key in changed_keys:
            base_query = base_queries[key]
            head_query = head_queries[key]
            base_probes, head_probes = probe_both(
                base_query.sql,
                head_query.sql,
                base_schema,
                head_schema,
                fixtures,
            )
            profile, budget = _evaluate_profiles(
                head_query,
                base_query,
                head_schema,
                base_schema,
                fixtures,
                manifest,
                review_today,
            )
            findings.append(
                Finding(
                    kind="changed",
                    dao=head_query.dao,
                    signature=head_query.signature,
                    method=head_query.method,
                    line=head_query.line,
                    base={"record": _query_record(base_query), "probes": base_probes},
                    head={"record": _query_record(head_query), "probes": head_probes},
                    callers=repository.callers(head_info.resolved, head_query.method),
                    reproduce=reproduce_command(base_revision, head_revision),
                    high_work=_is_high_work(base_probes, head_probes),
                    plan_changed=_plan_changed(base_probes, head_probes),
                    notes=[],
                    profile=profile,
                    budget=budget,
                )
            )

        # Added queries
        for key in added_keys:
            head_query = head_queries[key]
            _, head_probes = probe_both(
                None,
                head_query.sql,
                base_schema,
                head_schema,
                fixtures,
            )
            profile, budget = _evaluate_profiles(
                head_query,
                None,
                head_schema,
                None,
                fixtures,
                manifest,
                review_today,
            )
            findings.append(
                Finding(
                    kind="added",
                    dao=head_query.dao,
                    signature=head_query.signature,
                    method=head_query.method,
                    line=head_query.line,
                    base=None,
                    head={"record": _query_record(head_query), "probes": head_probes},
                    callers=repository.callers(head_info.resolved, head_query.method),
                    reproduce=reproduce_command(base_revision, head_revision),
                    high_work=_is_high_work(None, head_probes),
                    plan_changed=False,
                    notes=["no baseline query exists at the base revision"],
                    profile=profile,
                    budget=budget,
                )
            )

        # Schema change replay for unchanged and renamed queries (indexes, tables, migrations).
        replayed = 0
        if schema_changed:
            replay_pairs = [
                (
                    base_queries[key],
                    head_queries[key],
                    "unchanged query replayed because the schema changed",
                )
                for key in unchanged_keys
            ]
            replay_pairs.extend(
                (
                    base_queries[old_key],
                    head_queries[new_key],
                    "renamed query replayed because the schema changed",
                )
                for old_key, new_key in moved_pairs
            )
            for base_query, head_query, note in replay_pairs:
                base_probes = {
                    str(size): probe_query(base_query.sql, base_schema, size, fixtures)
                    for size in FIXTURE_SIZES
                }
                head_probes = {
                    str(size): probe_query(head_query.sql, head_schema, size, fixtures)
                    for size in FIXTURE_SIZES
                }
                replayed += 1
                plan_changed = _plan_changed(base_probes, head_probes)
                work_changed = any(
                    _callbacks(base_probes, size) != _callbacks(head_probes, size)
                    for size in FIXTURE_SIZES
                ) or any(
                    bool(base_probes[str(size)].get("capped"))
                    != bool(head_probes[str(size)].get("capped"))
                    for size in FIXTURE_SIZES
                )
                profile, budget = _evaluate_profiles(
                    head_query,
                    base_query,
                    head_schema,
                    base_schema,
                    fixtures,
                    manifest,
                    review_today,
                )
                profile_changed, profile_plan_changed = _profile_metrics_changed(budget)
                if plan_changed or work_changed or profile_changed:
                    findings.append(
                        Finding(
                            kind="schema_replay",
                            dao=head_query.dao,
                            signature=head_query.signature,
                            method=head_query.method,
                            line=head_query.line,
                            base={
                                "record": _query_record(base_query),
                                "probes": base_probes,
                            },
                            head={
                                "record": _query_record(head_query),
                                "probes": head_probes,
                            },
                            callers=repository.callers(head_info.resolved, head_query.method),
                            reproduce=reproduce_command(base_revision, head_revision),
                            high_work=_is_high_work(base_probes, head_probes),
                            plan_changed=plan_changed or profile_plan_changed,
                            notes=[note],
                            profile=profile,
                            budget=budget,
                        )
                    )
    finally:
        fixtures.close()

    # New gaps compared to the base revision, including generated/raw declarations.
    base_gap_ids = {gap_identity(gap) for gap in base_gaps}
    new_gaps = [gap for gap in head_gaps if gap_identity(gap) not in base_gap_ids]
    disappeared_base_gaps = [
        gap for gap in base_gaps if gap_identity(gap) not in {gap_identity(g) for g in head_gaps}
    ]

    removed_records = [_query_record(base_queries[key]) for key in removed_keys]
    moved_records = [
        {
            "base": _query_record(base_queries[old_key]),
            "head": _query_record(head_queries[new_key]),
            "reason": "identity/signature renamed; SQL fingerprint unchanged",
        }
        for old_key, new_key in moved_pairs
    ]

    findings.sort(
        key=lambda finding: (
            finding.kind,
            finding.dao,
            finding.line or 0,
            finding.signature,
        )
    )

    all_budget_warnings = [
        warning
        for finding in findings
        for warning in (finding.budget or {}).get("warnings", [])
    ]
    suppressed_warnings = sum(
        1 for warning in all_budget_warnings if warning.get("suppressed")
    )
    unreviewed_warnings = len(all_budget_warnings) - suppressed_warnings
    profile_assertion_failures = sum(
        1
        for warning in all_budget_warnings
        if warning.get("kind") == "profile_assertion_failed"
    )
    plan_warnings = sum(
        1
        for warning in all_budget_warnings
        if warning.get("kind") in ("plan_changed", "planner_stats_plan_changed")
    )
    applied_exceptions: list[dict[str, Any]] = []
    seen_applied: set[tuple[str, str, str]] = set()
    for finding in findings:
        for exception in (finding.budget or {}).get("exceptions_applied", []):
            marker = (exception["dao"], exception["signature"], exception["expires"])
            if marker in seen_applied:
                continue
            seen_applied.add(marker)
            applied_exceptions.append(exception)

    fixture_tables = sorted(
        {
            table
            for family in FIXTURE_FAMILIES
            for table in family.get("tables", [])
        }
    )
    fixture_families = [str(family["name"]) for family in FIXTURE_FAMILIES]
    actual_engine = current_engine()
    engine_matches = manifest["engine"] == actual_engine
    fixture_matches = manifest["fixture_version"] == FIXTURE_VERSION
    calibrated = engine_matches and fixture_matches

    return {
        "base": base_info.resolved,
        "head": head_info.resolved,
        "base_requested": base_revision,
        "head_requested": head_revision,
        "sqlite_version": sqlite3.sqlite_version,
        "fixture_version": FIXTURE_VERSION,
        "fixture": {
            "families": fixture_families,
            "populated_tables": fixture_tables,
            "matching_rows": MATCHING_ROWS,
            "matching_timestamps": "fixed rows use base/base+3/base+6; unrelated bulk rows use 0",
            "sizes": list(FIXTURE_SIZES),
            "write_fixture_size": WRITE_FIXTURE_SIZE,
            "planner_statistics_pass": True,
            "parameters": (
                "profile scenarios resolve key hits/misses, rare/common rows, "
                "nullable boundaries, cursors and list sizes"
            ),
            "legacy_probe_parameters": "one list item; known boundary 1; unfamiliar zero/empty",
            "progress_interval": PROGRESS_INTERVAL,
            "legacy_probe_cap_callbacks": PROBE_CAP,
            "profile_probe_cap_callbacks": manifest["probe_cap_callbacks"],
            "write_probe_cap_callbacks": manifest["write_probe_cap_callbacks"],
        },
        "budget_manifest": {
            "engine": manifest["engine"],
            "fixture_version": manifest["fixture_version"],
            "actual_engine": actual_engine,
            "actual_fixture_version": FIXTURE_VERSION,
            "engine_matches": engine_matches,
            "fixture_matches": fixture_matches,
            "calibrated": calibrated,
            "exceptions_total": len(manifest["exceptions"]),
            "exceptions_applied": applied_exceptions,
            "exceptions_expired": expired_exceptions,
        },
        "schemas": {
            "base": {"version": base_schema.version, "fingerprint": base_schema.fingerprint},
            "head": {"version": head_schema.version, "fingerprint": head_schema.fingerprint},
            "changed": schema_changed,
            "changes": schema_changes,
        },
        "summary": {
            "unchanged_queries": len(unchanged_keys),
            "changed_queries": len(changed_keys),
            "added_queries": len(added_keys),
            "removed_queries": len(removed_keys),
            "renamed_queries": len(moved_pairs),
            "base_gaps": len(base_gaps),
            "head_gaps": len(head_gaps),
            "new_gaps": len(new_gaps),
            "disappeared_base_gaps": len(disappeared_base_gaps),
            "schema_changed": schema_changed,
            "schema_replayed_queries": replayed if schema_changed else 0,
            "findings": len(findings),
            "high_work_findings": sum(1 for finding in findings if finding.high_work),
            "plan_changed_findings": sum(1 for finding in findings if finding.plan_changed),
            "profile_evaluated_queries": sum(1 for finding in findings if finding.budget),
            "budget_warnings": len(all_budget_warnings),
            "unreviewed_budget_warnings": unreviewed_warnings,
            "budget_exceptions_applied": suppressed_warnings,
            "profile_assertion_failures": profile_assertion_failures,
            "budget_manifest_calibrated": calibrated,
            "budget_uncalibrated_warnings": sum(
                1 for warning in all_budget_warnings if warning["kind"] == "budget_uncalibrated"
            ),
            "plan_warnings": plan_warnings,
            "manifest_exceptions_expired": len(expired_exceptions),
        },
        "findings": [_finding_record(finding) for finding in findings],
        "removed": removed_records,
        "renamed": moved_records,
        "gaps": {
            "base": [_gap_record(gap) for gap in base_gaps],
            "head": [_gap_record(gap) for gap in head_gaps],
            "new": [_gap_record(gap) for gap in new_gaps],
            "disappeared": [_gap_record(gap) for gap in disappeared_base_gaps],
        },
        "coverage_limits": [
            "only literal @Query declarations in data-module DAO files are analyzed",
            "app interface database, Python SQLite connections and generated Room operations are not covered",
            "fixture families populate deterministic synthetic rows for supported data-module tables; missing tables are skipped",
            "legacy smoke probes still use synthetic zero/empty parameters and can miss row-dependent cost",
            "budget warnings are report-only initial hypotheses; reviewed exceptions require owner, reason and expiry",
        ],
    }


def reproduce_command(base: str, head: str) -> str:
    return f"python3 scripts/diagnostics/room_query_review.py {base} {head}"


def _finding_record(finding: Finding) -> dict[str, Any]:
    return {
        "kind": finding.kind,
        "module": MODULE,
        "dao": finding.dao,
        "method": finding.method,
        "signature": finding.signature,
        "line": finding.line,
        "base": finding.base,
        "head": finding.head,
        "callers": finding.callers,
        "reproduce": finding.reproduce,
        "high_work": finding.high_work,
        "plan_changed": finding.plan_changed,
        "notes": finding.notes,
        "profile": finding.profile,
        "budget": finding.budget,
    }


def _probe_text(probes: dict[str, Any] | None, size: int) -> str:
    if probes is None:
        return "no baseline"
    probe = probes.get(str(size))
    if not probe:
        return "not probed"
    if not probe.get("executed"):
        return f"not executed ({probe.get('reason')})"
    rows = probe.get("rows")
    callbacks = probe.get("callbacks")
    capped = " capped" if probe.get("capped") else ""
    return f"{callbacks} callbacks, rows={rows}{capped}"


def _compact_value(value: Any) -> str:
    if isinstance(value, (dict, list)):
        return json.dumps(value, sort_keys=True, separators=(",", ":"))
    return str(value)


def _budget_warning_text(warning: dict[str, Any]) -> str:
    parts = [str(warning.get("kind", "warning"))]
    scenario = warning.get("scenario")
    if scenario is not None:
        parts.append(f"scenario={scenario}")
    pass_name = warning.get("pass")
    if pass_name is not None:
        parts.append(f"pass={pass_name}")
    size = warning.get("size")
    if size is not None:
        parts.append(f"size={size}")
    if warning.get("actual") is not None:
        parts.append(f"actual={_compact_value(warning.get('actual'))}")
    if warning.get("limit") is not None:
        parts.append(f"limit={_compact_value(warning.get('limit'))}")
    detail = warning.get("detail")
    if detail:
        parts.append(f"- {detail}")
    return " ".join(parts)


def format_report(result: dict[str, Any]) -> str:
    summary = result["summary"]
    schemas = result["schemas"]
    fixture = result.get("fixture", {})
    budget_manifest = result.get("budget_manifest", {})
    sizes = fixture.get("sizes", list(FIXTURE_SIZES))
    manifest_line = (
        f"Budget manifest: engine={budget_manifest.get('engine')} "
        f"fixture={budget_manifest.get('fixture_version')} "
        f"exceptions={budget_manifest.get('exceptions_total')} "
        f"(actual engine={budget_manifest.get('actual_engine')} "
        f"fixture={budget_manifest.get('actual_fixture_version')})"
    )
    manifest_mismatches: list[str] = []
    if budget_manifest.get("engine_matches") is False:
        manifest_line += " [ENGINE MISMATCH]"
        manifest_mismatches.append(
            f"engine manifest={budget_manifest.get('engine')} "
            f"actual={budget_manifest.get('actual_engine')}"
        )
    if budget_manifest.get("fixture_matches") is False:
        manifest_line += " [FIXTURE MISMATCH]"
        manifest_mismatches.append(
            f"fixture manifest={budget_manifest.get('fixture_version')} "
            f"actual={budget_manifest.get('actual_fixture_version')}"
        )
    lines = [
        "## Room query regression review (report-only)",
        "",
        f"Base: `{result['base']}` ({result['base_requested']})",
        f"Head: `{result['head']}` ({result['head_requested']})",
        f"Host SQLite {result['sqlite_version']} · schema data.ColumbaDatabase "
        f"v{schemas['base']['version']} -> v{schemas['head']['version']} · "
        f"fixture {result['fixture_version']}",
        f"Fixture sizes: {', '.join(str(size) for size in sizes)} rows; "
        f"~{MATCHING_ROWS} matching rows per family; "
        f"{len(fixture.get('families', []))} families / {len(fixture.get('populated_tables', []))} tables; "
        f"write fixture {fixture.get('write_fixture_size', WRITE_FIXTURE_SIZE)} rows; "
        f"planner-statistics second pass; "
        f"progress interval {PROGRESS_INTERVAL} (~100 SQLite instructions/callback)",
        f"Probe caps: profile {fixture.get('profile_probe_cap_callbacks', '?')} callbacks; "
        f"disposable write {fixture.get('write_probe_cap_callbacks', '?')}; "
        f"legacy smoke {fixture.get('legacy_probe_cap_callbacks', PROBE_CAP)}",
        manifest_line,
        "",
        "Summary: "
        f"unchanged={summary['unchanged_queries']} changed={summary['changed_queries']} "
        f"added={summary['added_queries']} removed={summary['removed_queries']} "
        f"renamed={summary['renamed_queries']} gaps={summary['base_gaps']}->{summary['head_gaps']} "
        f"new_gaps={summary['new_gaps']} schema_changed={summary['schema_changed']} "
        f"replayed={summary['schema_replayed_queries']} findings={summary['findings']} "
        f"high_work={summary['high_work_findings']} plan_changes={summary['plan_changed_findings']} "
        f"profile_evaluated={summary.get('profile_evaluated_queries', 0)} "
        f"budget_warnings={summary.get('budget_warnings', 0)} "
        f"unreviewed_budget={summary.get('unreviewed_budget_warnings', 0)} "
        f"budget_exceptions={summary.get('budget_exceptions_applied', 0)} "
        f"budget_uncalibrated={summary.get('budget_uncalibrated_warnings', 0)} "
        f"budget_manifest_calibrated={summary.get('budget_manifest_calibrated')} "
        f"plan_warnings={summary.get('plan_warnings', 0)} "
        f"assertion_failures={summary.get('profile_assertion_failures', 0)}",
    ]
    if manifest_mismatches:
        lines.append(
            "BUDGET CALIBRATION MISMATCH: "
            + "; ".join(manifest_mismatches)
            + ". Calibrated budget policies are disabled; profile budget warnings are uncalibrated."
        )
    if budget_manifest.get("exceptions_expired"):
        lines.append("Expired manifest exceptions (not suppressing warnings):")
        for exception in budget_manifest["exceptions_expired"]:
            lines.append(
                f"  - {exception['dao']} `{exception['signature']}` "
                f"owner={exception['owner']} expired={exception['expires']}: "
                f"{exception['reason']}"
            )
    if budget_manifest.get("exceptions_total") and summary.get("findings") == 0:
        lines.append("Manifest exceptions: none applied because no findings were evaluated.")
    if schemas["changes"]:
        lines.append("Schema changes:")
        for change in schemas["changes"]:
            lines.append(f"  - {change}")

    if result["findings"]:
        lines.append("")
        lines.append("Findings:")
        for finding in result["findings"]:
            kind = finding["kind"].upper()
            marker = " [HIGH WORK]" if finding["high_work"] else ""
            if finding["plan_changed"]:
                marker += " [PLAN CHANGED]"
            line_ref = f"{finding['dao']}:{finding['line']}" if finding["line"] else finding["dao"]
            lines.append(f"[{kind}] {line_ref} `{finding['signature']}`{marker}")
            base = finding.get("base")
            head = finding.get("head")
            if base:
                lines.append(
                    "  base work: "
                    + "; ".join(
                        f"{size}={_probe_text(base['probes'], size)}"
                        for size in FIXTURE_SIZES
                    )
                )
            if head:
                lines.append(
                    "  head work: "
                    + "; ".join(
                        f"{size}={_probe_text(head['probes'], size)}"
                        for size in FIXTURE_SIZES
                    )
                )
            base_probe = base["probes"].get(str(FIXTURE_SIZES[-1])) if base else None
            head_probe = head["probes"].get(str(FIXTURE_SIZES[-1])) if head else None
            if base_probe and head_probe and base_probe.get("executed") and head_probe.get("executed"):
                base_callbacks = base_probe.get("callbacks")
                head_callbacks = head_probe.get("callbacks")
                if base_callbacks is not None and head_callbacks is not None:
                    ratio = (
                        "inf"
                        if base_callbacks == 0
                        else f"{head_callbacks / base_callbacks:.1f}x"
                    )
                    delta = head_callbacks - base_callbacks
                    lines.append(
                        f"  growth at {FIXTURE_SIZES[-1]}: {ratio} "
                        f"({delta:+d} callbacks)"
                    )
            plan_base = base_probe.get("plan") if base_probe else None
            plan_head = head_probe.get("plan") if head_probe else None
            if plan_base or plan_head:
                lines.append(
                    "  base plan: "
                    + (" -> ".join(plan_base) if plan_base else "(no baseline plan)")
                )
                lines.append(
                    "  head plan: " + (" -> ".join(plan_head) if plan_head else "(not executed)")
                )
            callers = finding.get("callers") or []
            if callers:
                lines.append("  callers: " + ", ".join(callers))
            else:
                lines.append("  callers: none found in literal Kotlin calls")
            profile = finding.get("profile")
            if profile:
                features = ", ".join(profile.get("features") or []) or "-"
                tables = ", ".join(profile.get("tables") or []) or "-"
                lines.append(
                    f"  profile: {profile['kind']}:{profile['mode']} "
                    f"high_volume={profile['high_volume']} tables={tables} "
                    f"features={features}"
                )
            budget = finding.get("budget")
            if budget:
                warnings = budget.get("warnings", [])
                lines.append(
                    f"  budget: {budget['budget_key']} warnings={len(warnings)} "
                    f"exceptions={len(budget.get('exceptions_applied', []))}"
                )
                if warnings:
                    for warning in warnings:
                        marker = "[EXCEPTION]" if warning.get("suppressed") else "[BUDGET WARNING]"
                        lines.append(
                            f"  {marker} {_budget_warning_text(warning)}"
                        )
                        if warning.get("suppressed") and warning.get("exception"):
                            exception = warning["exception"]
                            lines.append(
                                f"    exception: owner={exception['owner']} "
                                f"expires={exception['expires']} "
                                f"reason={exception['reason']}"
                            )
                        if warning.get("expired_exception"):
                            exception = warning["expired_exception"]
                            lines.append(
                                f"    expired exception ignored: owner={exception['owner']} "
                                f"expires={exception['expires']} "
                                f"reason={exception['reason']}"
                            )
                else:
                    lines.append("  budget warnings: none")
            for note in finding.get("notes") or []:
                lines.append(f"  note: {note}")
            lines.append(f"  reproduce: {finding['reproduce']}")

    if result["removed"]:
        lines.append("")
        lines.append("Removed queries:")
        for record in result["removed"]:
            line_ref = f"{record['dao']}:{record['line']}" if record["line"] else record["dao"]
            lines.append(f"  - {line_ref} `{record['signature']}`")

    if result["renamed"]:
        lines.append("")
        lines.append("Renamed/moved queries (SQL unchanged):")
        for pair in result["renamed"]:
            base_rec, head_rec = pair["base"], pair["head"]
            lines.append(f"  - `{base_rec['signature']}` -> `{head_rec['signature']}`")

    gaps = result["gaps"]
    if gaps["head"]:
        lines.append("")
        lines.append("Uncovered / unsupported DAO declarations (gaps):")
        new_ids = {
            (gap["dao"], gap["signature"] or gap["method"] or f"line:{gap['line']}", gap["kind"])
            for gap in gaps["new"]
        }
        for gap in gaps["head"]:
            marker = " [NEW]" if (
                gap["dao"],
                gap["signature"] or gap["method"] or f"line:{gap['line']}",
                gap["kind"],
            ) in new_ids else ""
            method = gap["signature"] or gap["method"] or "(unparsed)"
            lines.append(
                f"  - GAP{marker} {gap['dao']}:{gap['line']} {gap['kind']} "
                f"`{method}`: {gap['reason']}"
            )
        if gaps["disappeared"]:
            lines.append(f"  Disappeared base gaps: {len(gaps['disappeared'])}")
    else:
        lines.append("")
        lines.append("Uncovered / unsupported DAO declarations (gaps): none recorded in head")

    lines.extend(
        [
            "",
            "Coverage limits: " + "; ".join(result["coverage_limits"]) + ".",
            "Report-only: findings and gaps are printed without failing the run.",
            "Budget warnings are report-only hypotheses; exceptions require reviewed owner, reason and expiry.",
        ]
    )
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("base", help="base revision to compare against")
    parser.add_argument("head", help="head revision to review")
    parser.add_argument("--root", default=".", help="repository root (default: current directory)")
    parser.add_argument(
        "--manifest",
        default=None,
        help="reviewed budget/exception manifest JSON (default: scripts/diagnostics/query_budget_manifest.json)",
    )
    parser.add_argument("--json", action="store_true", help="print underlying JSON records")
    parser.add_argument(
        "--strict",
        action="store_true",
        help="exit 1 when findings or new gaps exist (not used in report-only CI)",
    )
    args = parser.parse_args(argv)
    try:
        result = review(
            Path(args.root),
            args.base,
            args.head,
            manifest_path=Path(args.manifest) if args.manifest else None,
        )
    except DiagnosticError as exc:
        print(f"room_query_review: {exc}", file=sys.stderr)
        return 2
    except sqlite3.Error as exc:
        print(f"room_query_review: SQLite failure: {exc}", file=sys.stderr)
        return 2
    if args.json:
        print(json.dumps(result, indent=2, sort_keys=True))
    else:
        print(format_report(result))
    if args.strict and (
        result["findings"] or result["summary"]["new_gaps"] or result["removed"]
    ):
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
