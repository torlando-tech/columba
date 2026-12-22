"""Profile budgets, fixture safety probes and reviewed exception manifest.

This module consumes the deterministic fixture families and profile scenarios.
It measures read scenarios in read-only SQLite connections and write scenarios
in disposable file snapshots, asserts expected result behavior before comparing
work, and emits report-only budget warnings.  Limits are keyed by profile,
SQLite engine and fixture version; outliers must be declared in the reviewed
manifest with owner, reason and expiry.
"""

from __future__ import annotations

import hashlib
import json
import math
import re
import shutil
import sqlite3
import tempfile
from datetime import date
from pathlib import Path
from typing import Any

from kotlin_queries import QueryDeclaration
from query_fixtures import FIXTURE_VERSION, WRITE_FIXTURE_SIZE
from query_profiles import Profile, Scenario, mask_sql_literals, normalized_sql, sql_tables
from sqlite_support import (
    DiagnosticError,
    execute_dml_with_work,
    execute_with_work,
    materialized_bytes,
    plan_metrics,
    query_plan,
)

DEFAULT_MANIFEST_PATH = Path(__file__).with_name("query_budget_manifest.json")
MANIFEST_VERSION = 1
FIXED_PROFILE_KINDS = frozenset(
    {"lookup", "existence", "paged_list", "incremental_count"}
)
PROFILE_POLICY_KEYS = {
    "lookup": "lookup:lookup",
    "existence": "existence:existence",
    "paged_list": "paged_list:paged_list",
    "incremental_count": "incremental_count:incremental_count",
    "export": "export:row_export",
    "write": "write:write",
}
POLICY_REQUIRED_FIELDS = {
    "lookup:lookup": (
        "small_callbacks_ceiling",
        "scaling_ratio",
        "scaling_delta_callbacks",
        "base_ratio",
        "base_delta_callbacks",
    ),
    "existence:existence": (
        "small_callbacks_ceiling",
        "scaling_ratio",
        "scaling_delta_callbacks",
        "base_ratio",
        "base_delta_callbacks",
    ),
    "paged_list:paged_list": (
        "small_callbacks_ceiling",
        "scaling_ratio",
        "scaling_delta_callbacks",
        "base_ratio",
        "base_delta_callbacks",
    ),
    "incremental_count:incremental_count": (
        "small_callbacks_ceiling",
        "scaling_ratio",
        "scaling_delta_callbacks",
        "base_ratio",
        "base_delta_callbacks",
    ),
    "export:row_export": (
        "callbacks_per_returned_row_ceiling",
        "absolute_callbacks_ceiling",
        "zero_row_absolute_callbacks_ceiling",
    ),
    "export:intentional_scan": (
        "callbacks_per_returned_row_ceiling",
        "absolute_callbacks_ceiling",
        "zero_row_absolute_callbacks_ceiling",
    ),
    "write:write": (
        "callbacks_ceiling",
        "wal_growth_bytes_ceiling",
    ),
}
NON_SUPPRESSIBLE_WARNING_KINDS = frozenset(
    {
        "profile_assertion_failed",
        "scenario_execution_failed",
        "planner_stats_plan_changed",
        "plan_changed",
        "budget_uncalibrated",
    }
)
REQUIRED_EXCEPTION_FIELDS = ("dao", "signature", "owner", "reason", "expires")


def current_engine() -> str:
    """Return the SQLite major/minor engine key used to scope budgets."""
    parts = sqlite3.sqlite_version.split(".")
    return f"sqlite3-{parts[0]}.{parts[1]}"


def load_manifest(path: Path | None = None) -> dict[str, Any]:
    """Load and validate the reviewed budget manifest."""
    manifest_path = Path(path) if path is not None else DEFAULT_MANIFEST_PATH
    try:
        document = json.loads(manifest_path.read_text(encoding="utf-8"))
    except OSError as exc:
        raise DiagnosticError(f"cannot read budget manifest {manifest_path}: {exc}") from exc
    except json.JSONDecodeError as exc:
        raise DiagnosticError(f"invalid budget manifest JSON {manifest_path}: {exc}") from exc
    return validate_manifest(document)


def _require_number(value: Any, field: str) -> float:
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        raise DiagnosticError(f"manifest budget field {field!r} must be a number")
    try:
        number = float(value)
    except OverflowError as exc:
        raise DiagnosticError(
            f"manifest budget field {field!r} must be finite"
        ) from exc
    if not math.isfinite(number):
        raise DiagnosticError(f"manifest budget field {field!r} must be finite")
    if number < 0:
        raise DiagnosticError(f"manifest budget field {field!r} must be non-negative")
    return number


def validate_manifest(document: Any) -> dict[str, Any]:
    """Validate manifest shape and return a normalized copy."""
    if not isinstance(document, dict):
        raise DiagnosticError("budget manifest must be a JSON object")
    if document.get("manifest_version") != MANIFEST_VERSION:
        raise DiagnosticError(
            f"budget manifest_version must be {MANIFEST_VERSION}, "
            f"got {document.get('manifest_version')!r}"
        )
    engine = document.get("engine")
    if not isinstance(engine, str) or not engine.startswith("sqlite3-"):
        raise DiagnosticError("budget manifest engine must be a string like 'sqlite3-3.45'")
    fixture_version = document.get("fixture_version")
    if not isinstance(fixture_version, str) or not fixture_version:
        raise DiagnosticError("budget manifest fixture_version must be a non-empty string")
    progress_interval = document.get("progress_interval")
    if not isinstance(progress_interval, int) or progress_interval <= 0:
        raise DiagnosticError("budget manifest progress_interval must be a positive integer")
    probe_cap = document.get("probe_cap_callbacks")
    if not isinstance(probe_cap, int) or probe_cap <= 0:
        raise DiagnosticError("budget manifest probe_cap_callbacks must be a positive integer")
    write_probe_cap = document.get("write_probe_cap_callbacks", 5_000)
    if not isinstance(write_probe_cap, int) or write_probe_cap <= 0:
        raise DiagnosticError(
            "budget manifest write_probe_cap_callbacks must be a positive integer"
        )

    policies = document.get("policies")
    if not isinstance(policies, dict) or not policies:
        raise DiagnosticError("budget manifest policies must be a non-empty object")
    normalized_policies: dict[str, dict[str, Any]] = {}
    for key, policy in policies.items():
        if not isinstance(key, str) or key not in POLICY_REQUIRED_FIELDS:
            raise DiagnosticError(f"manifest has unknown policy {key!r}")
        if not isinstance(policy, dict):
            raise DiagnosticError(f"manifest policy {key!r} must be an object")
        clean = dict(policy)
        for field in POLICY_REQUIRED_FIELDS[key]:
            if field not in clean:
                raise DiagnosticError(f"manifest policy {key!r} requires {field!r}")
            clean[field] = _require_number(clean[field], f"{key}.{field}")
        for field, value in clean.items():
            if field not in POLICY_REQUIRED_FIELDS[key]:
                clean[field] = _require_number(value, f"{key}.{field}")
        normalized_policies[key] = clean

    exceptions = document.get("exceptions", [])
    if not isinstance(exceptions, list):
        raise DiagnosticError("budget manifest exceptions must be a list")
    normalized_exceptions: list[dict[str, Any]] = []
    for index, entry in enumerate(exceptions):
        if not isinstance(entry, dict):
            raise DiagnosticError(f"manifest exception {index} must be an object")
        for field in REQUIRED_EXCEPTION_FIELDS:
            value = entry.get(field)
            if not isinstance(value, str) or not value.strip():
                raise DiagnosticError(
                    f"manifest exception {index} requires a non-empty {field!r}"
                )
        try:
            date.fromisoformat(entry["expires"])
        except ValueError as exc:
            raise DiagnosticError(
                f"manifest exception {index} has invalid expiry date {entry['expires']!r}"
            ) from exc
        if "scenarios" in entry:
            scenarios = entry["scenarios"]
            if not isinstance(scenarios, list) or not all(isinstance(v, str) for v in scenarios):
                raise DiagnosticError(
                    f"manifest exception {index} scenarios must be a list of strings"
                )
        if "passes" in entry:
            passes = entry["passes"]
            if not isinstance(passes, list) or not all(isinstance(v, str) for v in passes):
                raise DiagnosticError(
                    f"manifest exception {index} passes must be a list of strings"
                )
        normalized_exceptions.append(dict(entry))

    return {
        **document,
        "write_probe_cap_callbacks": write_probe_cap,
        "policies": normalized_policies,
        "exceptions": normalized_exceptions,
    }


def _expectation_holds(expectation: str, rows: list[tuple[Any, ...]] | None) -> bool:
    if expectation == "rows_positive":
        return bool(rows)
    if expectation == "rows_zero":
        return not rows
    if expectation == "scalar_truthy":
        if not rows:
            return False
        return bool(rows[0][0])
    if expectation == "scalar_falsy":
        if not rows:
            return True
        return not bool(rows[0][0])
    return False


def measure_read_scenario(
    connection: sqlite3.Connection,
    record: QueryDeclaration,
    scenario: Scenario,
    *,
    interval: int,
    cap: int,
) -> dict[str, Any]:
    """Execute one read scenario and verify its expected result before counting work."""
    try:
        plan = query_plan(connection, record.sql, scenario.params)
        plan_info = plan_metrics(plan)
    except sqlite3.Error as exc:
        return {
            "executed": False,
            "reason": f"EXPLAIN QUERY PLAN failed: {exc}",
            "callbacks": None,
            "rows": None,
            "bytes_materialized": None,
            "capped": False,
            "plan": None,
            "sort_work": None,
            "full_scan_steps": None,
            "expectation": scenario.expectation,
            "expectation_ok": None,
        }
    try:
        result = execute_with_work(
            connection, record.sql, scenario.params, interval=interval, cap=cap
        )
    except sqlite3.Error as exc:
        return {
            "executed": False,
            "reason": f"probe execution failed: {exc}",
            "callbacks": None,
            "rows": None,
            "bytes_materialized": None,
            "capped": False,
            "plan": plan,
            "sort_work": plan_info["sort_work"],
            "full_scan_steps": plan_info["full_scan_steps"],
            "expectation": scenario.expectation,
            "expectation_ok": None,
        }
    expectation_ok: bool | None
    rows_count: int | None
    bytes_value: int | None
    if result.capped or result.rows is None:
        expectation_ok = None
        rows_count = None
        bytes_value = None
    else:
        expectation_ok = _expectation_holds(scenario.expectation, result.rows)
        rows_count = len(result.rows)
        bytes_value = materialized_bytes(result.rows)
    return {
        "executed": True,
        "reason": None,
        "callbacks": result.callbacks,
        "rows": rows_count,
        "bytes_materialized": bytes_value,
        "capped": result.capped,
        "plan": plan,
        "sort_work": plan_info["sort_work"],
        "full_scan_steps": plan_info["full_scan_steps"],
        "expectation": scenario.expectation,
        "expectation_ok": expectation_ok,
    }


def _table_digest(connection: sqlite3.Connection, tables: list[str]) -> str:
    digest = hashlib.sha256()
    for table in tables:
        try:
            rows = connection.execute(
                f'SELECT rowid, * FROM "{table}" ORDER BY rowid'
            ).fetchall()
        except sqlite3.Error:
            rows = connection.execute(f'SELECT * FROM "{table}"').fetchall()
        digest.update(table.encode("utf-8"))
        digest.update(repr(rows).encode("utf-8"))
    return digest.hexdigest()


def _write_expectation_holds(
    expectation: str,
    affected_rows: int | None,
    digest_changed: bool,
) -> bool:
    if expectation == "affected_positive":
        return affected_rows is not None and affected_rows > 0 and digest_changed
    if expectation == "affected_zero":
        return affected_rows == 0 and not digest_changed
    return True


def measure_write_scenario(
    snapshot_path: Path,
    record: QueryDeclaration,
    scenario: Scenario,
    *,
    interval: int,
    cap: int,
) -> dict[str, Any]:
    """Execute one write scenario against an isolated disposable snapshot.

    The snapshot is copied into a temporary directory, switched to WAL mode and
    mutated in a single transaction.  The probe records affected rows, whether
    the committed row content changed, transaction count and WAL byte growth.
    """
    tables = list(sql_tables(record.sql))
    with tempfile.TemporaryDirectory(prefix="columba-query-write-") as temp_dir:
        work_path = Path(temp_dir) / "snapshot.sqlite"
        shutil.copyfile(snapshot_path, work_path)
        connection = sqlite3.connect(str(work_path))
        try:
            connection.execute("PRAGMA foreign_keys = OFF")
            connection.execute("PRAGMA journal_mode = WAL")
            wal_path = Path(str(work_path) + "-wal")
            before_wal = wal_path.stat().st_size if wal_path.exists() else 0
            try:
                plan = query_plan(connection, record.sql, scenario.params)
                plan_info = plan_metrics(plan)
            except sqlite3.Error as exc:
                return {
                    "executed": False,
                    "reason": f"EXPLAIN QUERY PLAN failed: {exc}",
                    "callbacks": None,
                    "affected_rows": None,
                    "committed_effect": None,
                    "transactions": 0,
                    "committed": False,
                    "wal_growth_bytes": None,
                    "capped": False,
                    "plan": None,
                    "sort_work": None,
                    "full_scan_steps": None,
                    "expectation": scenario.expectation,
                    "expectation_ok": None,
                }
            before_digest = _table_digest(connection, tables)
            connection.execute("BEGIN")
            try:
                result = execute_dml_with_work(
                    connection,
                    record.sql,
                    scenario.params,
                    interval=interval,
                    cap=cap,
                )
            except sqlite3.Error as exc:
                connection.rollback()
                return {
                    "executed": False,
                    "reason": f"write probe failed: {exc}",
                    "callbacks": None,
                    "affected_rows": None,
                    "committed_effect": None,
                    "transactions": 1,
                    "committed": False,
                    "wal_growth_bytes": None,
                    "capped": False,
                    "plan": plan,
                    "sort_work": plan_info["sort_work"],
                    "full_scan_steps": plan_info["full_scan_steps"],
                    "expectation": scenario.expectation,
                    "expectation_ok": None,
                }
            if result.capped or result.affected_rows is None:
                connection.rollback()
                after_wal = wal_path.stat().st_size if wal_path.exists() else 0
                return {
                    "executed": True,
                    "reason": "write probe capped; snapshot rolled back",
                    "callbacks": result.callbacks,
                    "affected_rows": None,
                    "committed_effect": None,
                    "transactions": 1,
                    "committed": False,
                    "wal_growth_bytes": after_wal - before_wal,
                    "capped": result.capped,
                    "plan": plan,
                    "sort_work": plan_info["sort_work"],
                    "full_scan_steps": plan_info["full_scan_steps"],
                    "expectation": scenario.expectation,
                    "expectation_ok": None,
                }
            connection.commit()
            after_digest = _table_digest(connection, tables)
            after_wal = wal_path.stat().st_size if wal_path.exists() else 0
            digest_changed = before_digest != after_digest
            expectation_ok = _write_expectation_holds(
                scenario.expectation, result.affected_rows, digest_changed
            )
            return {
                "executed": True,
                "reason": None,
                "callbacks": result.callbacks,
                "affected_rows": result.affected_rows,
                "committed_effect": digest_changed,
                "transactions": 1,
                "committed": True,
                "wal_growth_bytes": after_wal - before_wal,
                "capped": result.capped,
                "plan": plan,
                "sort_work": plan_info["sort_work"],
                "full_scan_steps": plan_info["full_scan_steps"],
                "expectation": scenario.expectation,
                "expectation_ok": expectation_ok,
            }
        finally:
            connection.close()


def policy_for_profile(
    manifest: dict[str, Any], profile: Profile
) -> tuple[str | None, dict[str, Any] | None, str | None]:
    """Return (policy key, policy, mismatch reason) for one profile.

    Budgets only apply when both engine and fixture version match the reviewed
    manifest, so counts from another SQLite build or fixture family cannot
    silently reuse incompatible limits.
    """
    engine = current_engine()
    fixture_version = FIXTURE_VERSION
    reason: str | None = None
    if engine != manifest["engine"]:
        reason = f"engine {engine} does not match manifest {manifest['engine']}"
    elif fixture_version != manifest["fixture_version"]:
        reason = (
            f"fixture {fixture_version} does not match manifest "
            f"{manifest['fixture_version']}"
        )
    policy_key = PROFILE_POLICY_KEYS.get(profile.kind)
    if profile.kind == "export" and profile.mode == "intentional_scan":
        policy_key = "export:intentional_scan"
    if policy_key is None:
        reason = reason or f"no policy declared for {profile.kind}:{profile.mode}"
        return policy_key, None, reason
    policy = manifest["policies"].get(policy_key)
    if policy is None:
        reason = reason or f"manifest missing policy {policy_key!r}"
        return policy_key, None, reason
    return policy_key, policy, reason


def _warning(
    *,
    kind: str,
    metric: str,
    policy_key: str | None,
    scenario: str | None = None,
    pass_name: str | None = None,
    size: int | None = None,
    limit: Any = None,
    actual: Any = None,
    detail: str = "",
    **extra: Any,
) -> dict[str, Any]:
    warning: dict[str, Any] = {
        "kind": kind,
        "metric": metric,
        "policy_key": policy_key,
        "scenario": scenario,
        "pass": pass_name,
        "size": size,
        "limit": limit,
        "actual": actual,
        "detail": detail,
        "suppressed": False,
        "suppressible": kind not in NON_SUPPRESSIBLE_WARNING_KINDS,
    }
    warning.update(extra)
    return warning


def budget_warnings_for_profile(
    profile: Profile,
    metrics: dict[str, dict[str, Any]],
    *,
    manifest: dict[str, Any],
    base_profile: Profile | None = None,
    base_metrics: dict[str, dict[str, Any]] | None = None,
) -> list[dict[str, Any]]:
    """Evaluate one profile's fixture metrics and emit report-only warnings."""
    warnings: list[dict[str, Any]] = []
    policy_key, policy, mismatch_reason = policy_for_profile(manifest, profile)
    engine = current_engine()
    fixture_version = FIXTURE_VERSION

    # Result assertions and safety caps are checked before comparing any work.
    for pass_name, by_size in metrics.items():
        for size_key, scenarios in by_size.items():
            size = int(size_key)
            for scenario_name, metric in scenarios.items():
                if not metric.get("executed"):
                    warnings.append(
                        _warning(
                            kind="scenario_execution_failed",
                            metric="execution",
                            policy_key=policy_key,
                            scenario=scenario_name,
                            pass_name=pass_name,
                            size=size,
                            actual=metric.get("reason"),
                            detail="fixture scenario could not execute the query",
                        )
                    )
                    continue
                if metric.get("capped"):
                    cap_limit = (
                        manifest.get("write_probe_cap_callbacks", 5_000)
                        if profile.kind == "write"
                        else manifest["probe_cap_callbacks"]
                    )
                    warnings.append(
                        _warning(
                            kind="probe_capped",
                            metric="callbacks",
                            policy_key=policy_key,
                            scenario=scenario_name,
                            pass_name=pass_name,
                            size=size,
                            limit=cap_limit,
                            actual=metric.get("callbacks"),
                            detail="safety cap reached; work and committed behavior are incomplete",
                        )
                    )
                    continue
                if metric.get("expectation_ok") is False:
                    actual = (
                        metric.get("affected_rows")
                        if profile.kind == "write"
                        else metric.get("rows")
                    )
                    warnings.append(
                        _warning(
                            kind="profile_assertion_failed",
                            metric="result",
                            policy_key=policy_key,
                            scenario=scenario_name,
                            pass_name=pass_name,
                            size=size,
                            limit=metric.get("expectation"),
                            actual=actual,
                            detail="fixture result did not match the expected profile behavior",
                            committed_effect=metric.get("committed_effect"),
                        )
                    )

    # Planner statistics pass: warn whenever statistics change a query plan.
    if "unanalyzed" in metrics and "planner_stats" in metrics:
        common_sizes = sorted(
            set(metrics["unanalyzed"]) & set(metrics["planner_stats"]), key=int
        )
        for size_key in common_sizes:
            left = metrics["unanalyzed"][size_key]
            right = metrics["planner_stats"][size_key]
            for scenario_name in sorted(set(left) & set(right)):
                left_plan = left[scenario_name].get("plan")
                right_plan = right[scenario_name].get("plan")
                if left_plan and right_plan and left_plan != right_plan:
                    warnings.append(
                        _warning(
                            kind="planner_stats_plan_changed",
                            metric="plan",
                            policy_key=policy_key,
                            scenario=scenario_name,
                            pass_name="planner_stats",
                            size=int(size_key),
                            actual=right_plan,
                            base_plan=left_plan,
                            detail="ANALYZE changed EXPLAIN QUERY PLAN between fixture passes",
                        )
                    )

    # Base/head plan changes are warned for every profile that has a baseline.
    if base_metrics:
        for pass_name, by_size in metrics.items():
            base_by_size = base_metrics.get(pass_name)
            if not base_by_size:
                continue
            for size_key, scenarios in by_size.items():
                base_scenarios = base_by_size.get(size_key)
                if not base_scenarios:
                    continue
                for scenario_name in sorted(set(scenarios) & set(base_scenarios)):
                    base_plan = base_scenarios[scenario_name].get("plan")
                    head_plan = scenarios[scenario_name].get("plan")
                    if base_plan and head_plan and base_plan != head_plan:
                        warnings.append(
                            _warning(
                                kind="plan_changed",
                                metric="plan",
                                policy_key=policy_key,
                                scenario=scenario_name,
                                pass_name=pass_name,
                                size=int(size_key),
                                actual=head_plan,
                                base_plan=base_plan,
                                detail="EXPLAIN QUERY PLAN changed between base and head",
                            )
                        )

    if mismatch_reason is not None or policy is None:
        warnings.append(
            _warning(
                kind="budget_uncalibrated",
                metric="budget",
                policy_key=policy_key,
                actual={
                    "engine": engine,
                    "fixture_version": fixture_version,
                },
                limit={
                    "engine": manifest["engine"],
                    "fixture_version": manifest["fixture_version"],
                },
                detail=mismatch_reason or "no calibrated policy applies; fix the manifest",
            )
        )
        return warnings

    if profile.kind in FIXED_PROFILE_KINDS:
        small_ceiling = policy.get("small_callbacks_ceiling")
        scaling_ratio = policy.get("scaling_ratio")
        scaling_delta = policy.get("scaling_delta_callbacks")
        base_ratio = policy.get("base_ratio")
        base_delta = policy.get("base_delta_callbacks")
        for pass_name, by_size in metrics.items():
            if "1000" in by_size:
                for scenario_name, metric in by_size["1000"].items():
                    if not metric.get("executed") or metric.get("capped"):
                        continue
                    callbacks = metric.get("callbacks") or 0
                    if small_ceiling is not None and callbacks > small_ceiling:
                        warnings.append(
                            _warning(
                                kind="fixed_small_ceiling",
                                metric="callbacks",
                                policy_key=policy_key,
                                scenario=scenario_name,
                                pass_name=pass_name,
                                size=1000,
                                limit=int(small_ceiling),
                                actual=callbacks,
                                detail="small-fixture fixed overhead exceeds the absolute floor",
                            )
                        )
                    large_metric = by_size.get("40000", {}).get(scenario_name)
                    if large_metric and large_metric.get("executed") and not large_metric.get("capped"):
                        large_callbacks = large_metric.get("callbacks") or 0
                        delta = large_callbacks - callbacks
                        if (
                            scaling_delta is not None
                            and scaling_ratio is not None
                            and delta > scaling_delta
                            and large_callbacks > scaling_ratio * callbacks
                        ):
                            warnings.append(
                                _warning(
                                    kind="fixed_scaling",
                                    metric="callbacks",
                                    policy_key=policy_key,
                                    scenario=scenario_name,
                                    pass_name=pass_name,
                                    size=40000,
                                    limit={
                                        "ratio": scaling_ratio,
                                        "delta_callbacks": scaling_delta,
                                    },
                                    actual={"callbacks": large_callbacks, "small_callbacks": callbacks},
                                    detail=(
                                        "work exceeds both the scaling ratio and delta floor "
                                        "while unrelated fixture rows grew 40x"
                                    ),
                                )
                            )
            if base_metrics and base_profile and base_profile.kind in FIXED_PROFILE_KINDS:
                base_by_size = base_metrics.get(pass_name, {})
                for size_key, scenarios in by_size.items():
                    base_scenarios = base_by_size.get(size_key, {})
                    for scenario_name, metric in scenarios.items():
                        if not metric.get("executed") or metric.get("capped"):
                            continue
                        base_metric = base_scenarios.get(scenario_name)
                        if not base_metric or not base_metric.get("executed") or base_metric.get("capped"):
                            continue
                        head_callbacks = metric.get("callbacks") or 0
                        base_callbacks = base_metric.get("callbacks") or 0
                        delta = head_callbacks - base_callbacks
                        if (
                            base_delta is not None
                            and base_ratio is not None
                            and delta > base_delta
                            and (base_callbacks == 0 or head_callbacks > base_ratio * base_callbacks)
                        ):
                            warnings.append(
                                _warning(
                                    kind="fixed_base_threshold",
                                    metric="callbacks",
                                    policy_key=policy_key,
                                    scenario=scenario_name,
                                    pass_name=pass_name,
                                    size=int(size_key),
                                    limit={
                                        "ratio": base_ratio,
                                        "delta_callbacks": base_delta,
                                    },
                                    actual={
                                        "head_callbacks": head_callbacks,
                                        "base_callbacks": base_callbacks,
                                        "delta": delta,
                                    },
                                    detail=(
                                        "head work exceeds both the baseline ratio and "
                                        "extra-instruction floor"
                                    ),
                                )
                            )
        return warnings

    if profile.kind == "export":
        per_row_ceiling = policy.get("callbacks_per_returned_row_ceiling")
        absolute_ceiling = policy.get("absolute_callbacks_ceiling")
        zero_row_ceiling = policy.get("zero_row_absolute_callbacks_ceiling")
        for pass_name, by_size in metrics.items():
            for size_key, scenarios in by_size.items():
                size = int(size_key)
                for scenario_name, metric in scenarios.items():
                    if not metric.get("executed") or metric.get("capped"):
                        continue
                    callbacks = metric.get("callbacks") or 0
                    rows = metric.get("rows")
                    if rows is not None and rows > 0:
                        per_row = callbacks / rows
                        if per_row_ceiling is not None and per_row > per_row_ceiling:
                            warnings.append(
                                _warning(
                                    kind="export_per_row",
                                    metric="callbacks_per_returned_row",
                                    policy_key=policy_key,
                                    scenario=scenario_name,
                                    pass_name=pass_name,
                                    size=size,
                                    limit=per_row_ceiling,
                                    actual=per_row,
                                    rows=rows,
                                    callbacks=callbacks,
                                    detail="work per returned export row exceeds its budget",
                                )
                            )
                        if absolute_ceiling is not None and callbacks > absolute_ceiling:
                            warnings.append(
                                _warning(
                                    kind="export_absolute",
                                    metric="callbacks",
                                    policy_key=policy_key,
                                    scenario=scenario_name,
                                    pass_name=pass_name,
                                    size=size,
                                    limit=int(absolute_ceiling),
                                    actual=callbacks,
                                    rows=rows,
                                    detail="export absolute ceiling exceeded",
                                )
                            )
                    elif rows == 0:
                        if zero_row_ceiling is not None and callbacks > zero_row_ceiling:
                            warnings.append(
                                _warning(
                                    kind="export_zero_row_absolute",
                                    metric="callbacks",
                                    policy_key=policy_key,
                                    scenario=scenario_name,
                                    pass_name=pass_name,
                                    size=size,
                                    limit=int(zero_row_ceiling),
                                    actual=callbacks,
                                    rows=0,
                                    detail="zero-row export scenario exceeds its absolute ceiling",
                                )
                            )
        return warnings

    if profile.kind == "write":
        callbacks_ceiling = policy.get("callbacks_ceiling")
        wal_ceiling = policy.get("wal_growth_bytes_ceiling")
        for pass_name, by_size in metrics.items():
            for size_key, scenarios in by_size.items():
                size = int(size_key)
                for scenario_name, metric in scenarios.items():
                    if not metric.get("executed") or metric.get("capped"):
                        continue
                    callbacks = metric.get("callbacks") or 0
                    if callbacks_ceiling is not None and callbacks > callbacks_ceiling:
                        warnings.append(
                            _warning(
                                kind="write_callbacks",
                                metric="callbacks",
                                policy_key=policy_key,
                                scenario=scenario_name,
                                pass_name=pass_name,
                                size=size,
                                limit=int(callbacks_ceiling),
                                actual=callbacks,
                                affected_rows=metric.get("affected_rows"),
                                detail="write probe work exceeds its ceiling",
                            )
                        )
                    wal_growth = metric.get("wal_growth_bytes")
                    if wal_ceiling is not None and wal_growth is not None and wal_growth > wal_ceiling:
                        warnings.append(
                            _warning(
                                kind="write_wal_growth",
                                metric="wal_growth_bytes",
                                policy_key=policy_key,
                                scenario=scenario_name,
                                pass_name=pass_name,
                                size=size,
                                limit=int(wal_ceiling),
                                actual=wal_growth,
                                affected_rows=metric.get("affected_rows"),
                                transactions=metric.get("transactions"),
                                detail="write commit WAL growth exceeds its ceiling",
                            )
                        )
        return warnings

    return warnings


def _exception_matches(
    entry: dict[str, Any],
    record: QueryDeclaration,
    warning: dict[str, Any],
) -> bool:
    if entry["dao"] != record.dao or entry["signature"] != record.signature:
        return False
    if entry.get("method") and entry["method"] != record.method:
        return False
    scenarios = entry.get("scenarios")
    if scenarios and warning.get("scenario") not in scenarios:
        return False
    passes = entry.get("passes")
    if passes and warning.get("pass") not in passes:
        return False
    return True


def _exception_summary(entry: dict[str, Any]) -> dict[str, Any]:
    return {
        "dao": entry["dao"],
        "signature": entry["signature"],
        "method": entry.get("method"),
        "owner": entry["owner"],
        "reason": entry["reason"],
        "expires": entry["expires"],
        "scenarios": entry.get("scenarios"),
        "passes": entry.get("passes"),
    }


def classify_exceptions(
    manifest: dict[str, Any], today: date | None = None
) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    """Split manifest exceptions into active and expired entries."""
    current = today or date.today()
    active: list[dict[str, Any]] = []
    expired: list[dict[str, Any]] = []
    for entry in manifest.get("exceptions", []):
        if date.fromisoformat(entry["expires"]) < current:
            expired.append(_exception_summary(entry))
        else:
            active.append(entry)
    return active, expired


def apply_exceptions(
    manifest: dict[str, Any],
    record: QueryDeclaration,
    warnings: list[dict[str, Any]],
    today: date | None = None,
) -> tuple[list[dict[str, Any]], list[dict[str, Any]], list[dict[str, Any]]]:
    """Attach reviewed exceptions to suppressible outlier warnings.

    Returns (updated warnings, applied exceptions, expired exceptions).
    Expired exceptions never suppress a warning.
    """
    active, expired = classify_exceptions(manifest, today)
    applied: list[dict[str, Any]] = []
    seen_applied: set[tuple[str, str, str]] = set()
    for warning in warnings:
        if not warning.get("suppressible", True):
            continue
        match = next(
            (entry for entry in active if _exception_matches(entry, record, warning)),
            None,
        )
        if match is not None:
            summary = _exception_summary(match)
            warning["suppressed"] = True
            warning["exception"] = summary
            marker = (match["dao"], match["signature"], match["expires"])
            if marker not in seen_applied:
                seen_applied.add(marker)
                applied.append(summary)
            continue
        expired_match = next(
            (entry for entry in manifest.get("exceptions", [])
             if date.fromisoformat(entry["expires"]) < (today or date.today())
             and _exception_matches(entry, record, warning)),
            None,
        )
        if expired_match is not None:
            warning["expired_exception"] = _exception_summary(expired_match)
    return warnings, applied, expired
