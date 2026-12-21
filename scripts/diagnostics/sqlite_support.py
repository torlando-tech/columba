"""Shared host-SQLite helpers for Columba query diagnostics.

Host SQLite is used only for deterministic, synthetic work estimates. The
diagnostics deliberately avoid Android Room mapping, invalidation frequency,
CPU cycles, and battery energy.
"""

from __future__ import annotations

import json
import sqlite3
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Iterable


@dataclass(frozen=True)
class WorkProbe:
    callbacks: int
    rows: list[tuple[Any, ...]] | None
    capped: bool

    @property
    def row_count(self) -> int | None:
        return None if self.rows is None else len(self.rows)


class DiagnosticError(Exception):
    """A visible diagnostic/tool failure, never a performance finding."""


def find_latest_schema(schema_dir: Path) -> tuple[int, dict[str, Any]]:
    """Load the highest-numbered exported Room schema and verify its version."""
    versioned: list[tuple[int, Path]] = []
    if schema_dir.is_dir():
        for path in schema_dir.glob("*.json"):
            if path.stem.isdigit():
                versioned.append((int(path.stem), path))
    if not versioned:
        raise DiagnosticError(f"no exported Room schema JSON found under {schema_dir}")
    file_version, path = max(versioned)
    try:
        document = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise DiagnosticError(f"cannot read Room schema {path}: {exc}") from exc
    database = document.get("database")
    if not isinstance(database, dict):
        raise DiagnosticError(f"Room schema {path} has no database object")
    advertised_version = database.get("version")
    if advertised_version != file_version:
        raise DiagnosticError(
            f"Room schema {path.name} advertises version {advertised_version!r}, "
            f"not {file_version}"
        )
    if not isinstance(database.get("entities"), list):
        raise DiagnosticError(f"Room schema {path.name} has no entities list")
    return file_version, database


def schema_statements(database: dict[str, Any]) -> Iterable[str]:
    """Yield table/index CREATE statements with Room's ${TABLE_NAME} resolved."""
    for entity in database["entities"]:
        table_name = entity.get("tableName")
        if not isinstance(table_name, str) or not table_name:
            raise DiagnosticError("Room schema entity without a tableName")
        create_sql = entity.get("createSql")
        if not isinstance(create_sql, str):
            raise DiagnosticError(f"Room schema entity {table_name} has no createSql")
        yield create_sql.replace("${TABLE_NAME}", table_name)
        for index in entity.get("indices", []):
            index_sql = index.get("createSql")
            if not isinstance(index_sql, str):
                raise DiagnosticError(
                    f"Room schema index {index.get('name')!r} on {table_name} has no createSql"
                )
            yield index_sql.replace("${TABLE_NAME}", table_name)
    for view in database.get("views", []):
        view_name = view.get("viewName")
        if not isinstance(view_name, str) or not view_name:
            raise DiagnosticError("Room schema view without a viewName")
        view_sql = view.get("createSql")
        if not isinstance(view_sql, str):
            raise DiagnosticError(f"Room schema view {view_name} has no createSql")
        yield view_sql.replace("${TABLE_NAME}", view_name)


def build_database(
    database: dict[str, Any],
    *,
    path: Path | None = None,
) -> sqlite3.Connection:
    """Create a fresh SQLite database (in memory by default) from an exported Room schema."""
    connection = sqlite3.connect(":memory:" if path is None else str(path))
    connection.execute("PRAGMA foreign_keys = OFF")
    for statement in schema_statements(database):
        connection.execute(statement)
    return connection


def execute_with_work(
    connection: sqlite3.Connection,
    sql: str,
    params: dict[str, Any],
    *,
    interval: int,
    cap: int,
) -> WorkProbe:
    """Execute SQL and count progress callbacks, aborting at ``cap`` callbacks.

    With ``interval == 1`` every callback approximates one SQLite VM instruction.
    With ``interval == 100`` one callback approximates 100 instructions.
    """
    callbacks = 0
    capped = False

    def handler() -> int:
        nonlocal callbacks, capped
        callbacks += 1
        if callbacks >= cap:
            capped = True
            return 1
        return 0

    connection.set_progress_handler(handler, interval)
    try:
        rows = connection.execute(sql, params).fetchall()
    except sqlite3.OperationalError as exc:
        if capped or "interrupted" in str(exc):
            return WorkProbe(callbacks=callbacks, rows=None, capped=True)
        raise
    finally:
        connection.set_progress_handler(None, 0)
    return WorkProbe(callbacks=callbacks, rows=rows, capped=False)


def query_plan(
    connection: sqlite3.Connection,
    sql: str,
    params: dict[str, Any] | None = None,
) -> list[str]:
    """Return EXPLAIN QUERY PLAN detail strings for diagnostic output only."""
    rows = connection.execute("EXPLAIN QUERY PLAN " + sql, params or {}).fetchall()
    return [str(row[3]) for row in rows]
