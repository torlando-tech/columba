"""Reusable query profiles and deterministic scenario planning.

Profiles classify literal Room SQL by workload shape and generate synthetic
scenarios that exercise hit/miss keys, rare common cases, nullable filters,
IN-list sizes, pagination cursors and write operations before work is compared.
"""

from __future__ import annotations

import re
from dataclasses import dataclass, field
from typing import Any

from kotlin_queries import QueryDeclaration
from query_fixtures import HIGH_VOLUME_TABLES, KEYSPACE, Keyspace, MATCHING_ROWS, BASE_TIMESTAMP

PROFILE_KINDS = (
    "lookup",
    "existence",
    "paged_list",
    "incremental_count",
    "export",
    "write",
)

CURSOR_PARAM_NAMES = {
    "cursorTimestamp",
    "cursorHash",
    "afterMessageId",
    "afterIdentityHash",
    "afterSenderHash",
    "afterPeerHash",
    "offset",
}
INCREMENTAL_PARAM_NAMES = {"sinceTimestamp", "sinceHash"}
CUTOFF_PARAM_NAMES = {"cutoffTime", "cutoff", "cutoffAt", "gracePeriodCutoff"}
LIST_PARAM_NAMES = {
    "nodeTypes",
    "interfaceTypes",
    "statuses",
    "ids",
    "threadIds",
    "senderHashes",
    "peerHashes",
    "pathTableHashes",
}
RARE_KEY_PARAMS = {
    "destinationHash",
    "peerHash",
    "conversationHash",
    "identityHash",
    "localIdentityHash",
    "ownerIdentityHash",
    "callerIdentityHash",
    "remoteIdentityHash",
    "messageId",
    "callAttemptId",
    "senderHash",
    "threadId",
    "eventId",
    "query",
    "name",
    "id",
    "hash",
    "geohashPrefix",
}
LOOKUP_UNIQUE_PARAMS = {
    "messageId",
    "callAttemptId",
    "eventId",
    "interfaceId",
}
MISSABLE_PARAMS = RARE_KEY_PARAMS | LOOKUP_UNIQUE_PARAMS | LIST_PARAM_NAMES | {
    "maplibreRegionId",
    "status",
    "activeStatus",
    "latitude",
    "longitude",
}


@dataclass(frozen=True)
class Profile:
    kind: str
    mode: str
    tables: tuple[str, ...]
    high_volume: bool
    scalar: bool
    features: tuple[str, ...]
    reason: str


@dataclass(frozen=True)
class Scenario:
    name: str
    params: dict[str, Any]
    expectation: str
    description: str
    list_sizes: dict[str, int] = field(default_factory=dict)


def mask_sql_literals(sql: str) -> str:
    """Blank single-quoted SQL literals before scanning placeholders."""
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


def normalized_sql(sql: str) -> str:
    return re.sub(r"\s+", " ", sql).strip()


def sql_tables(sql: str) -> tuple[str, ...]:
    masked = normalized_sql(mask_sql_literals(sql))
    cte_names = set(re.findall(r"\b([A-Za-z_]\w*)\s+AS\s*\(", masked, re.IGNORECASE))
    tables: list[str] = []
    for match in re.finditer(
        r"\b(?:FROM|JOIN|UPDATE|INTO)\s+([A-Za-z_]\w*)", masked, re.IGNORECASE
    ):
        table = match.group(1)
        if table.lower() in {"select", "values"} or table in cte_names:
            continue
        if table not in tables:
            tables.append(table)
    return tuple(tables)


def placeholder_names(sql: str) -> set[str]:
    masked = mask_sql_literals(sql)
    return set(re.findall(r":([A-Za-z_]\w*)", masked))


def list_parameter_names(sql: str) -> set[str]:
    masked = mask_sql_literals(sql)
    names: set[str] = set()
    for match in re.finditer(r"\bIN\s*\(([^()]*)\)", masked, re.IGNORECASE):
        group = match.group(1)
        if "select" in group.lower():
            continue
        names.update(re.findall(r":([A-Za-z_]\w*)", group))
    return names


def is_write_sql(sql: str) -> bool:
    masked = normalized_sql(mask_sql_literals(sql)).upper()
    return bool(re.search(r"\b(?:UPDATE|INSERT\s+INTO|DELETE\s+FROM)\b", masked))


def is_scalar_select(sql: str) -> bool:
    masked = normalized_sql(mask_sql_literals(sql))
    return bool(
        re.match(
            r"SELECT\s+(?:COUNT\s*\(|SUM\s*\(|MAX\s*\(|MIN\s*\(|EXISTS\s*\()",
            masked,
            re.IGNORECASE,
        )
        or re.match(r"SELECT\s+COUNT\s*\(\s*\*\s*\)\s*>\s*0", masked, re.IGNORECASE)
    )


def is_existence_sql(sql: str) -> bool:
    masked = normalized_sql(mask_sql_literals(sql))
    return bool(
        re.match(r"SELECT\s+(?:EXISTS\s*\(|IFNULL\s*\(\s*EXISTS\b)", masked, re.IGNORECASE)
        or re.match(r"SELECT\s+COUNT\s*\(\s*\*\s*\)\s*>\s*0", masked, re.IGNORECASE)
    )


def _literal_limit_one(sql: str) -> bool:
    return bool(
        re.search(r"\bLIMIT\s+1\b", mask_sql_literals(sql), re.IGNORECASE)
    )


def _has_safe_miss_params(sql: str, params: set[str]) -> bool:
    masked = mask_sql_literals(sql)
    lowered = masked.lower()
    if re.search(r"\bnot\s+in\s*\(\s*select", lowered):
        # Missing identities/list contents can widen an exclusion delete.
        return False
    for name in params & (RARE_KEY_PARAMS | LOOKUP_UNIQUE_PARAMS | {"id", "maplibreRegionId"}):
        # Direct key predicates can be removed with a synthetic missing key.
        if re.search(
            rf"\b[A-Za-z_]\w*\s*(?:=|!=|<|>|<=|>=)\s*:{re.escape(name)}\b",
            masked,
            re.IGNORECASE,
        ):
            return True
        if re.search(
            rf"\b:{re.escape(name)}\b\s*(?:=|!=|<|>|<=|>=)",
            masked,
            re.IGNORECASE,
        ):
            return True
    return False


def infer_profile(record: QueryDeclaration) -> Profile:
    sql = record.sql
    norm = normalized_sql(sql)
    masked = mask_sql_literals(sql)
    tables = sql_tables(sql)
    params = placeholder_names(sql)
    lists = list_parameter_names(sql)
    nullable = [name for name in record.nullable_parameters if name in params]
    cursor_params = sorted(name for name in params if name in CURSOR_PARAM_NAMES)
    high_volume = any(table in HIGH_VOLUME_TABLES for table in tables)
    scalar = is_scalar_select(sql)
    features = [
        f"tables={','.join(tables) or '(none)'}",
        f"params={','.join(sorted(params)) or '(none)'}",
    ]
    if scalar:
        features.append("scalar_result")
    if lists:
        features.append("in_list_parameters=" + ",".join(sorted(lists)))
    if nullable:
        features.append("nullable_parameters=" + ",".join(nullable))
    if cursor_params:
        features.append("cursor_parameters=" + ",".join(cursor_params))

    def make(kind: str, mode: str, reason: str) -> Profile:
        return Profile(
            kind=kind,
            mode=mode,
            tables=tables,
            high_volume=high_volume,
            scalar=scalar,
            features=tuple(features),
            reason=reason,
        )

    if is_write_sql(sql):
        return make("write", "write", "SQL mutates a table; evaluated in disposable snapshots")
    if is_existence_sql(sql):
        return make("existence", "existence", "SELECT EXISTS or COUNT(*) > 0 existence predicate")
    if scalar and (
        "sinceTimestamp" in params
        or "sinceHash" in params
        or "countnewer" in record.method.lower()
        or "incremental" in record.method.lower()
    ):
        return make("incremental_count", "incremental_count", "scalar counter bounded by an incremental cursor")
    if "incremental" in record.method.lower():
        return make("incremental_count", "incremental_count", "method is an incremental counter")

    lower_method = record.method.lower()
    paged = (
        "paged" in lower_method
        or "page" in lower_method
        or "limit" in params
        or "offset" in params
        or bool(params & {"cursorTimestamp", "cursorHash", "afterMessageId", "afterSenderHash", "afterPeerHash"})
    )
    if paged:
        return make("paged_list", "paged_list", "LIMIT/OFFSET or keyset cursor pagination")

    if scalar:
        # Point-key scalar aggregates are bounded lookups; unkeyed/identity-only
        # aggregates are intentional scans (for example contact counts).
        point_key = bool(params & {"messageId", "callAttemptId", "destinationHash"})
        pair_key = "identityHash" in params and bool(params & {"conversationHash", "peerHash", "threadId"})
        if point_key or pair_key:
            return make("lookup", "lookup", "scalar aggregate bounded by a point or composite key")
        if record.method.lower() in {"observependingnotificationcount"}:
            # Indexed per-identity count with a fixed result cardinality.
            return make("lookup", "lookup", "scalar per-identity count with fixed predicate cardinality")
        return make(
            "export",
            "intentional_scan",
            "unkeyed scalar aggregate intentionally scans its table",
        )

    # Non-scalar SELECTs.
    has_literal_limit_one = _literal_limit_one(sql)
    unique = params & LOOKUP_UNIQUE_PARAMS
    table_set = set(tables)
    point = False
    if unique:
        point = True
    if "destinationHash" in params and table_set <= {
        "announces", "peer_icons", "preferred_propagation_nodes", "peer_activity",
        "contacts", "local_identities", "announce_interface_sightings",
    }:
        point = True
    if "hash" in params and table_set <= {"rmsp_servers"}:
        point = True
    if "senderHash" in params and table_set <= {"received_locations"} and has_literal_limit_one:
        point = True
    if "peerHash" in params and "identityHash" in params:
        if table_set <= {"conversations", "drafts"}:
            point = True
        elif table_set <= {"messages", "threads"} and has_literal_limit_one:
            point = True
    if "conversationHash" in params and "identityHash" in params:
        if table_set <= {"conversations", "drafts"}:
            point = True
        elif table_set <= {"messages", "threads"} and has_literal_limit_one:
            point = True
    if "peerHash" in params and table_set <= {"peer_identities", "blocked_peers"} and (
        "identityHash" in params or table_set == {"peer_identities"}
    ):
        point = True
    if "peerHash" in params and "identityHash" in params and table_set <= {"contacts"}:
        point = True
    if "localIdentityHash" in params and "remoteIdentityHash" in params and table_set <= {"blocked_peers"}:
        point = True
    if "identityHash" in params and table_set <= {"local_identities", "pending_delivery_status"}:
        point = True
        if table_set == {"pending_delivery_status"} and "messageHash" not in params:
            point = False
    if "threadId" in params and table_set <= {"threads", "drafts", "messages"}:
        if table_set <= {"threads", "drafts"} or has_literal_limit_one:
            point = True
    if "id" in params and table_set <= {"offline_map_regions", "custom_themes"}:
        point = True
    if "maplibreRegionId" in params and table_set <= {"offline_map_regions"}:
        point = True
    if "name" in params and table_set <= {"custom_themes"} and has_literal_limit_one:
        point = True
    if "interfaceId" in params and table_set <= {"interface_first_seen"}:
        point = True
    if has_literal_limit_one and "identityHash" in params and table_set <= {"announces"}:
        point = True
    if has_literal_limit_one and "identityHash" in params and table_set <= {"contacts"}:
        point = True
    if "callAttemptId" in params and table_set <= {"call_history", "call_history_deletions"}:
        point = True
    if point and not high_volume and "identityHash" in params and len(params) == 1:
        # Identity-only parent exports (contacts/conversations/messages/threads/calls)
        point = False
    if point:
        return make("lookup", "lookup", "point or fixed-cardinality keyed lookup")

    return make(
        "export",
        "row_export",
        "unbounded result set exports result rows (budget per returned row)",
    )


def _scalar_expectation(profile: Profile, positive: bool) -> str:
    if profile.kind == "existence":
        return "scalar_truthy" if positive else "scalar_falsy"
    if profile.scalar:
        return "scalar_truthy" if positive else "scalar_falsy"
    return "rows_positive" if positive else "rows_zero"


def plan_scenarios(
    record: QueryDeclaration,
    profile: Profile,
    *,
    fixture_size: int | None = None,
) -> list[Scenario]:
    """Generate deterministic scenarios for a profile.

    Parameter resolution is delegated to ``resolve_params`` in
    ``query_resolver`` so planning stays inspectable without SQL execution.
    """
    from query_resolver import resolve_params

    sql = record.sql
    params = placeholder_names(sql)
    lists = list_parameter_names(sql)
    nullable = [name for name in record.nullable_parameters if name in params]
    rare_capable = bool(params & RARE_KEY_PARAMS)
    scenarios: list[Scenario] = []

    def add(name: str, expectation: str, description: str, list_sizes: dict[str, int] | None = None) -> None:
        scenarios.append(
            Scenario(
                name=name,
                params=resolve_params(
                    record,
                    profile,
                    name,
                    KEYSPACE,
                    list_sizes or {},
                    fixture_size=fixture_size,
                ),
                expectation=expectation,
                description=description,
                list_sizes=list_sizes or {},
            )
        )

    if profile.kind == "write":
        expect_positive = "affected_positive"
        expect_zero = "affected_zero"
        add("hit_common", expect_positive, "write affects a common fixture row and commits a change", {})
        if rare_capable:
            add("hit_rare", expect_positive, "write affects a rare common-key fixture row", {})
        if _has_safe_miss_params(sql, params) or bool(params & CUTOFF_PARAM_NAMES):
            add("miss", expect_zero, "missing key or non-matching cutoff affects zero rows")
        if nullable:
            add("null_value", expect_positive, "nullable write parameter receives NULL")
            add("non_null_value", expect_positive, "nullable write parameter receives a non-null value")
        if lists:
            add("small_in", expect_positive, "one-element IN list affects fixture rows", {name: 1 for name in lists})
            add("large_in", expect_positive, "multi-element IN list affects fixture rows", {name: 3 for name in lists})
        return scenarios

    positive = _scalar_expectation(profile, True)
    negative = _scalar_expectation(profile, False)

    if profile.kind in {"lookup", "existence"}:
        add("hit_common", positive, "common key/filter returns expected result")
        if rare_capable:
            add("hit_rare", positive, "rare key returns expected result")
        if params:
            add("miss", negative, "missing key/filter returns no result")
        return scenarios

    if profile.kind == "paged_list":
        add("hit_common", positive, "first common page returns rows")
        if rare_capable:
            add("hit_rare", positive, "rare key page returns rows")
        add("miss", negative, "missing key, cursor or zero limit returns no rows")
        cursor_like = params & {
            "cursorTimestamp", "cursorHash", "afterMessageId", "afterIdentityHash",
            "afterSenderHash", "afterPeerHash", "offset",
        }
        if cursor_like:
            add("early_cursor", positive, "early cursor/offset returns a positive page")
            add("late_cursor", positive, "late cursor/offset returns a positive page")
        if nullable:
            add("null_value", positive, "nullable cursor/filter receives NULL")
            add("non_null_value", positive, "nullable cursor/filter receives a non-null value")
        if lists:
            add("small_in", positive, "one-element IN list keeps a positive page", {name: 1 for name in lists})
            add("large_in", positive, "multi-element IN list keeps a positive page", {name: 3 for name in lists})
        return scenarios

    if profile.kind == "incremental_count":
        add("hit_common", positive, "incremental boundary inside matching rows returns truthy/work result")
        add("early_cursor", positive, "early incremental boundary returns matching rows/count")
        add("late_cursor", positive, "late incremental boundary returns remaining matching rows/count")
        add("miss", negative, "boundary newer than all matching rows returns zero/empty")
        if nullable:
            add("null_value", positive, "nullable incremental boundary receives NULL")
            add("non_null_value", positive, "nullable incremental boundary receives a non-null value")
        if lists:
            add("small_in", positive, "one-element IN list at incremental boundary is positive", {name: 1 for name in lists})
            add("large_in", positive, "multi-element IN list at incremental boundary is positive", {name: 3 for name in lists})
        return scenarios

    # export / intentional scans
    add("hit_common", positive, "export hit returns rows or a truthy aggregate")
    if rare_capable:
        add("hit_rare", positive, "rare-key export returns rows or a truthy aggregate")
    if params & MISSABLE_PARAMS:
        add("miss", negative, "non-matching filter returns zero rows or a falsy aggregate")
    if lists:
        add("small_in", positive, "one-element IN list export returns positive rows/aggregate", {name: 1 for name in lists})
        add("large_in", positive, "multi-element IN list export returns positive rows/aggregate", {name: 3 for name in lists})
    if "includeArchived" in params:
        add("null_filter", positive, "archivedAt IS NULL filter returns rows")
        add("non_null_filter", positive, "archivedAt IS NOT NULL rows are included")
    if nullable:
        add("null_value", positive, "nullable filter/cursor receives NULL")
        add("non_null_value", positive, "nullable filter/cursor receives a non-null value")
    return scenarios
