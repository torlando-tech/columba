"""Deterministic synthetic parameter values for query profile scenarios.

Profiles describe what a query needs to exercise: common and rare matching
keys, missing keys that must produce zero rows, nullable filters, list sizes
and early/late cursors.  This module maps those scenario names onto values in
the shared synthetic fixture keyspace without reading personal data.
"""

from __future__ import annotations

import re
from typing import Any

from kotlin_queries import QueryDeclaration
from query_fixtures import (
    ARCHIVED_THREAD,
    BASE_TIMESTAMP,
    CALL_CONNECTED_COMMON,
    CALL_CONNECTED_RARE,
    CALL_FINALIZED_COMMON,
    CALL_FINALIZED_RARE,
    CALL_OPEN_COMMON,
    CALL_OPEN_RARE,
    CALL_RINGING_COMMON,
    COMMON_ANNOUNCE,
    COMMON_CLAIMED_MESSAGE,
    COMMON_CONVERSATION,
    COMMON_EVIDENCE_MESSAGE,
    COMMON_OUTGOING_MESSAGE,
    COMMON_PEER_IDENTITY,
    COMMON_PEER_NAME,
    COMMON_PENDING_MESSAGE,
    COMMON_THREAD,
    EMPTY_THREAD,
    FIXTURE_SIZES,
    LOCAL_DESTINATION,
    LOCAL_IDENTITY,
    MISSING_CALL,
    MISSING_DESTINATION,
    MISSING_EVENT,
    MISSING_IDENTITY,
    MISSING_INTERFACE,
    MISSING_MESSAGE,
    MISSING_PEER_IDENTITY,
    MISSING_THREAD,
    OFFLINE_ID_DEFAULT,
    OFFLINE_ID_ERROR,
    OFFLINE_ID_MISSING,
    OFFLINE_ID_READ,
    OFFLINE_ID_WRITE,
    OFFLINE_MAPLIBRE_ID,
    PENDING_COMMON_MESSAGE,
    PENDING_RARE_MESSAGE,
    RARE_ANNOUNCE,
    RARE_CLAIMED_MESSAGE,
    RARE_CONVERSATION,
    RARE_EMPTY_THREAD,
    RARE_EVIDENCE_MESSAGE,
    RARE_OUTGOING_MESSAGE,
    RARE_PEER_IDENTITY,
    RARE_PEER_NAME,
    RARE_PENDING_MESSAGE,
    RARE_THREAD,
    SECOND_DESTINATION,
    SECOND_IDENTITY,
    THEME_COMMON_NAME,
    THEME_ID_COMMON,
    THEME_ID_MISSING,
    THEME_ID_SECOND,
    THEME_ID_WRITE,
    THEME_SECOND_NAME,
    destination_hash,
    event_id,
    message_id,
    peer_identity_hash,
)
from query_profiles import (
    Profile,
    list_parameter_names,
    mask_sql_literals,
    normalized_sql,
    placeholder_names,
    sql_tables,
)

_BASE_LISTS: dict[str, list[Any]] = {
    "nodeTypes": ["PEER", "NODE", "PROPAGATION_NODE"],
    "interfaceTypes": ["tcp", "ble", "other"],
    "statuses": ["ACTIVE", "PENDING", "ERROR"],
    "ids": ["tcp", "ble", "missing-interface"],
    "threadIds": [COMMON_THREAD, ARCHIVED_THREAD, EMPTY_THREAD],
    "senderHashes": [COMMON_CONVERSATION, RARE_CONVERSATION, destination_hash(1)],
    "peerHashes": [COMMON_CONVERSATION, destination_hash(1), destination_hash(2)],
    "pathTableHashes": [COMMON_ANNOUNCE, destination_hash(1), destination_hash(3)],
}
_MISS_LISTS: dict[str, list[Any]] = {
    "nodeTypes": ["NO_SUCH_NODE_TYPE"],
    "interfaceTypes": ["no-such-interface"],
    "statuses": ["NO_SUCH_STATUS"],
    "ids": [MISSING_INTERFACE],
    "threadIds": [MISSING_THREAD],
    "senderHashes": [MISSING_DESTINATION],
    "peerHashes": [MISSING_DESTINATION],
    "pathTableHashes": [MISSING_DESTINATION],
}


def _variant(scenario: str) -> str:
    if scenario == "hit_rare":
        return "rare"
    if scenario == "miss":
        return "miss"
    return "common"


def _identity(variant: str) -> str:
    if variant == "rare":
        return SECOND_IDENTITY
    if variant == "miss":
        return MISSING_IDENTITY
    return LOCAL_IDENTITY


def _list_value(name: str, scenario: str, list_sizes: dict[str, int]) -> list[Any]:
    if scenario == "miss":
        return list(_MISS_LISTS.get(name, [MISSING_DESTINATION]))
    if scenario == "hit_rare":
        if name == "threadIds":
            return [RARE_THREAD]
        if name == "peerHashes":
            return [RARE_CONVERSATION]
        if name == "senderHashes":
            return [RARE_CONVERSATION]
    base = list(_BASE_LISTS.get(name, [""]))
    requested = list_sizes.get(name)
    if scenario in ("small_in", "large_in"):
        count = requested if requested is not None else (1 if scenario == "small_in" else 3)
        return base[:count]
    if requested is not None:
        return base[:requested]
    return base[:1]


def _query_value(method: str, variant: str, masked: str = "") -> str:
    search_terms = {
        "observehistory": ("Peer", "Rare"),
        "searchcontacts": ("Contact", "Rare"),
        "searchconversations": ("Peer", "Rare"),
        "searchenrichedconversations": ("Peer", "Rare"),
        "searchannounces": ("Peer", "Rare"),
        "searchenrichedannounces": ("Peer", "Rare"),
        "searchthemes": ("Theme", "Forest"),
    }
    if method in search_terms:
        common, rare = search_terms[method]
        if variant == "rare":
            return rare
        if variant == "miss":
            return "NoSuchMatch"
        return common
    filter_empty = {
        "getannouncesolderpage",
        "getannouncesnewerpage",
        "getarrivalfloor",
        "observeannouncecountnewerthan",
    }
    if method in filter_empty:
        if variant == "rare":
            return "Rare"
        if variant == "miss":
            return "NoSuchMatch"
        return ""
    if method == "findbypeername":
        if variant == "miss":
            return "NoSuchPeer"
        if "=" in masked:
            return RARE_PEER_NAME if variant == "rare" else COMMON_PEER_NAME
        return "Rare" if variant == "rare" else "Peer"
    # Equality filters on known fixture text columns need an exact row value;
    # LIKE filters can use a shared substring.
    equality_columns = {
        "peerName": (COMMON_PEER_NAME, RARE_PEER_NAME),
        "customNickname": ("Alice", "Rare Relay"),
        "name": (THEME_COMMON_NAME, THEME_SECOND_NAME),
        "title": ("Old thread", "Rare thread"),
    }
    lowered_masked = masked.lower()
    for column, (common_value, rare_value) in equality_columns.items():
        exact = re.search(rf"\b{re.escape(column.lower())}\s*=\s*:query\b", lowered_masked)
        if exact:
            if variant == "rare":
                return rare_value
            if variant == "miss":
                return "NoSuchMatch"
            return common_value
    if variant == "rare":
        return "Rare"
    if variant == "miss":
        return "NoSuchMatch"
    return ""


def _message_id_value(
    method: str,
    tables: set[str],
    masked: str,
    variant: str,
) -> str:
    if "message_signature_evidence" in tables and "messages" not in tables:
        if variant == "rare":
            return RARE_EVIDENCE_MESSAGE
        if variant == "miss":
            return MISSING_MESSAGE
        return COMMON_EVIDENCE_MESSAGE
    if "messages" in tables:
        if method == "acknotificationhandled":
            common, rare = COMMON_OUTGOING_MESSAGE, RARE_PENDING_MESSAGE
        elif method == "unacknotificationhandled":
            common, rare = COMMON_CLAIMED_MESSAGE, RARE_CLAIMED_MESSAGE
        elif method == "applypendingsignatureresolution":
            common, rare = COMMON_PENDING_MESSAGE, RARE_PENDING_MESSAGE
        else:
            common, rare = COMMON_OUTGOING_MESSAGE, RARE_OUTGOING_MESSAGE
        if variant == "rare":
            return rare
        if variant == "miss":
            return MISSING_MESSAGE
        return common
    if variant == "rare":
        return RARE_EVIDENCE_MESSAGE
    if variant == "miss":
        return MISSING_MESSAGE
    return COMMON_EVIDENCE_MESSAGE


def _call_attempt_value(
    method: str,
    tables: set[str],
    masked_lower: str,
    variant: str,
) -> str:
    if variant == "miss":
        return MISSING_CALL
    if "call_history_deletions" in tables and "call_history" not in tables:
        common, rare = CALL_FINALIZED_COMMON, CALL_FINALIZED_RARE
    elif "endedat is not null" in masked_lower:
        common, rare = CALL_FINALIZED_COMMON, CALL_FINALIZED_RARE
    elif "connectedat is not null" in masked_lower:
        common, rare = CALL_CONNECTED_COMMON, CALL_CONNECTED_RARE
    else:
        common, rare = CALL_OPEN_COMMON, CALL_OPEN_RARE
    return rare if variant == "rare" else common


_SUBQUERY_SELECT = re.compile(r"^\s*(?:SELECT|WITH)\b", re.IGNORECASE)
_TABLE_ALIAS_KEYWORDS = {
    "as", "where", "join", "left", "right", "inner", "outer", "cross", "on",
    "group", "order", "limit", "union", "set", "values", "select", "having",
    "using", "and", "or", "not", "indexed",
}


def _subquery_spans(sql: str) -> list[tuple[int, int]]:
    """Return parenthesized scalar/CTE subquery ranges in literal-masked SQL."""
    spans: list[tuple[int, int]] = []
    stack: list[int] = []
    for index, character in enumerate(sql):
        if character == "(":
            stack.append(index)
        elif character == ")" and stack:
            start = stack.pop()
            if _SUBQUERY_SELECT.match(sql[start + 1 : index]):
                spans.append((start, index + 1))
    return spans


def _scope_tables(
    sql: str,
    span_start: int | None,
    span_end: int | None,
    spans: list[tuple[int, int]],
) -> tuple[str, ...]:
    """Extract tables from one query scope with nested subqueries blanked."""
    if span_start is None:
        base_start, base_end = 0, len(sql)
    else:
        base_start, base_end = span_start + 1, span_end - 1
    scope = list(sql[base_start:base_end])
    for start, end in spans:
        if start <= base_start or end >= base_end + 1:
            continue
        for index in range(max(start, base_start), min(end, base_end)):
            scope[index - base_start] = " "
    return sql_tables("".join(scope))


def _table_aliases(masked: str) -> dict[str, str]:
    aliases: dict[str, str] = {}
    for match in re.finditer(
        r"\b(?:FROM|JOIN|UPDATE|INTO)\s+([A-Za-z_]\w*)"
        r"(?:\s+(?:AS\s+)?([A-Za-z_]\w*))?",
        masked,
        re.IGNORECASE,
    ):
        table = match.group(1)
        aliases.setdefault(table.lower(), table)
        alias = match.group(2)
        if alias and alias.lower() not in _TABLE_ALIAS_KEYWORDS:
            aliases[alias.lower()] = table
    return aliases


def _qualified_predicate_table(
    masked: str,
    placeholder_start: int,
    placeholder_end: int,
    aliases: dict[str, str],
) -> str | None:
    """Find the table qualifier on the column compared to one placeholder."""
    left = masked[max(0, placeholder_start - 64) : placeholder_start]
    match = re.search(
        r"(?:([A-Za-z_]\w*)\.)?([A-Za-z_]\w*)\s*"
        r"(?:=|!=|<>|<=|>=|<|>|LIKE)\s*$",
        left,
        re.IGNORECASE,
    )
    if match and match.group(1):
        return aliases.get(match.group(1).lower())
    right = masked[placeholder_end : min(len(masked), placeholder_end + 64)]
    match = re.match(
        r"\s*(?:=|!=|<>|<=|>=|<|>)\s*"
        r"(?:([A-Za-z_]\w*)\.)?([A-Za-z_]\w*)",
        right,
        re.IGNORECASE,
    )
    if match and match.group(1):
        return aliases.get(match.group(1).lower())
    return None


def parameter_table_context(sql: str, name: str) -> tuple[str, ...]:
    """Tables that own the filtered column for one named SQL placeholder.

    Each placeholder occurrence is scoped to its own query or scalar subquery,
    so tables referenced only by an unrelated scalar subquery do not override
    the outer predicate's table. Qualified predicate aliases resolve to their
    source table before falling back to the scope's tables.
    """
    masked = mask_sql_literals(sql)
    spans = _subquery_spans(masked)
    aliases = _table_aliases(masked)
    tables: list[str] = []
    for match in re.finditer(rf":{re.escape(name)}\b", masked):
        position, end = match.start(), match.end()
        qualified = _qualified_predicate_table(masked, position, end, aliases)
        if qualified:
            local = (qualified,)
        else:
            innermost: tuple[int, int] | None = None
            for start, span_end in spans:
                if start < position < span_end and (
                    innermost is None or start > innermost[0]
                ):
                    innermost = (start, span_end)
            if innermost is None:
                local = _scope_tables(masked, None, None, spans)
            else:
                local = _scope_tables(masked, innermost[0], innermost[1], spans)
        for table in local:
            if table not in tables:
                tables.append(table)
    return tuple(tables) or sql_tables(sql)


def _destination_value(
    method: str,
    tables: set[str],
    masked: str,
    variant: str,
) -> str:
    if "local_identities" in tables:
        common, rare = LOCAL_DESTINATION, SECOND_DESTINATION
    elif "contacts" in tables:
        if method == "setasmyrelay":
            common, rare = destination_hash(0), destination_hash(9)
        else:
            common, rare = destination_hash(0), destination_hash(8)
    elif "peer_icons" in tables:
        common, rare = destination_hash(0), destination_hash(9)
    elif "peer_activity" in tables:
        common, rare = destination_hash(0), destination_hash(9)
    elif "preferred_propagation_nodes" in tables:
        common, rare = destination_hash(2), destination_hash(8)
    elif "announce_interface_sightings" in tables:
        common, rare = COMMON_ANNOUNCE, RARE_ANNOUNCE
    else:
        common, rare = COMMON_ANNOUNCE, RARE_ANNOUNCE
    if variant == "miss":
        return MISSING_DESTINATION
    value = rare if variant == "rare" else common
    if re.search(r"LOWER\s*\(\s*:destinationHash\s*\)", masked, re.IGNORECASE):
        return value.upper()
    return value


def _peer_hash_value(variant: str, tables: set[str]) -> str:
    if variant == "miss":
        if "peer_identities" in tables and "blocked_peers" not in tables:
            return MISSING_PEER_IDENTITY
        return MISSING_DESTINATION
    if "peer_identities" in tables and "blocked_peers" not in tables:
        return RARE_PEER_IDENTITY if variant == "rare" else COMMON_PEER_IDENTITY
    if "blocked_peers" in tables:
        return destination_hash(8) if variant == "rare" else destination_hash(5)
    return RARE_CONVERSATION if variant == "rare" else COMMON_CONVERSATION


def _sender_hash_value(variant: str, tables: set[str]) -> str:
    if variant == "miss":
        return MISSING_DESTINATION
    if "received_locations" in tables and "messages" not in tables:
        return RARE_ANNOUNCE if variant == "rare" else destination_hash(0)
    return RARE_CONVERSATION if variant == "rare" else COMMON_CONVERSATION


def _thread_value(method: str, masked_lower: str, variant: str) -> bytes:
    if variant == "miss":
        return MISSING_THREAD
    if method == "deletethreadifempty" and "title is null" in masked_lower:
        return RARE_EMPTY_THREAD if variant == "rare" else EMPTY_THREAD
    return RARE_THREAD if variant == "rare" else COMMON_THREAD


def _cursor_value(name: str, method: str, scenario: str, variant: str) -> Any:
    older = "getannouncesolderpage" in method or "older" in method
    newer = "getannouncesnewerpage" in method or "newer" in method
    timestamp = name == "cursorTimestamp"
    if older:
        if scenario == "miss":
            return BASE_TIMESTAMP + 20 if timestamp else MISSING_DESTINATION
        if scenario == "early_cursor":
            return BASE_TIMESTAMP + 7 if timestamp else RARE_ANNOUNCE
        if scenario == "late_cursor":
            return BASE_TIMESTAMP + 6 if timestamp else RARE_ANNOUNCE
        if scenario == "non_null_value":
            return BASE_TIMESTAMP + 6 if timestamp else RARE_ANNOUNCE
        if scenario == "null_value":
            return None
        return None
    if newer:
        if scenario == "miss":
            return BASE_TIMESTAMP + 20 if timestamp else MISSING_DESTINATION
        if scenario == "late_cursor":
            return BASE_TIMESTAMP + 5 if timestamp else RARE_ANNOUNCE
        if scenario in ("small_in", "large_in"):
            return 1 if timestamp else RARE_ANNOUNCE
        return BASE_TIMESTAMP - 1000 if timestamp else RARE_ANNOUNCE
    if scenario == "miss":
        return BASE_TIMESTAMP + 20 if timestamp else MISSING_DESTINATION
    if scenario == "late_cursor":
        return BASE_TIMESTAMP + 5 if timestamp else RARE_ANNOUNCE
    return BASE_TIMESTAMP - 1000 if timestamp else RARE_ANNOUNCE


def _scalar_value(
    name: str,
    record: QueryDeclaration,
    profile: Profile,
    scenario: str,
    variant: str,
    tables: set[str],
    masked: str,
    masked_lower: str,
    method: str,
    resolved_lists: dict[str, list[Any]],
    type_by_name: dict[str, str],
    nullable: set[str],
    fixture_size: int,
) -> Any:
    is_write = profile.kind == "write"
    if name in ("nodeTypeCount", "interfaceTypeCount"):
        list_name = "nodeTypes" if name == "nodeTypeCount" else "interfaceTypes"
        if scenario in ("small_in", "large_in"):
            return len(resolved_lists.get(list_name, []))
        return 0
    if name == "limit":
        return 0 if variant == "miss" else 5
    if name == "offset":
        if variant == "miss":
            return 0
        return max(1, fixture_size // 2) if scenario == "late_cursor" else 0
    if name == "keep":
        return 5
    if name == "chunkIndex":
        return 99 if variant == "miss" else 0
    if name == "status":
        if is_write:
            if "pending_delivery_status" in tables:
                return "delivered"
            if "contacts" in tables:
                return "PENDING"
            if "offline_map_regions" in tables:
                return "COMPLETE"
            if "messages" in tables:
                return "delivered"
            return "COMPLETE"
        if "offline_map_regions" in tables:
            return "UNKNOWN" if variant == "miss" else "COMPLETE"
        return "UNKNOWN" if variant == "miss" else "COMPLETE"
    if name == "activeStatus":
        return "UNKNOWN" if variant == "miss" else "ACTIVE"
    if name == "signatureStatus":
        return "VERIFIED"
    if name == "activityType":
        return "message"
    if name in ("timestamp", "updatedAt", "lastSeenTimestamp", "addedTimestamp",
                "modifiedTimestamp", "completedAt", "endedAt", "ringingAt",
                "connectedAt", "archivedAt", "receivedAt", "activityAt"):
        return BASE_TIMESTAMP + 1000
    if name in ("cutoffTime", "cutoff", "gracePeriodCutoff"):
        if variant == "miss":
            return 0 if is_write else BASE_TIMESTAMP
        return BASE_TIMESTAMP + 100
    if name == "cutoffAt":
        if variant == "miss":
            return 0
        return BASE_TIMESTAMP + 100
    if name == "currentTime":
        return BASE_TIMESTAMP
    if name == "sinceTimestamp":
        if scenario == "late_cursor":
            return BASE_TIMESTAMP + 3
        if variant == "miss":
            return BASE_TIMESTAMP + 20
        if variant == "rare":
            return 1
        return 1
    if name == "sinceHash":
        if scenario == "late_cursor":
            return RARE_ANNOUNCE
        if variant == "miss":
            return MISSING_DESTINATION
        if variant == "rare":
            return RARE_ANNOUNCE
        return ""
    if name in ("cursorTimestamp", "cursorHash"):
        return _cursor_value(name, method, scenario, variant)
    if name == "afterSenderHash":
        if variant == "miss":
            return MISSING_DESTINATION
        if scenario == "late_cursor":
            return COMMON_CONVERSATION
        return ""
    if name == "afterMessageId":
        if variant == "miss":
            return MISSING_MESSAGE
        if scenario == "late_cursor":
            return COMMON_PENDING_MESSAGE
        return ""
    if name == "afterIdentityHash":
        if variant == "miss":
            return MISSING_IDENTITY
        return ""
    if name == "afterPeerHash":
        if variant == "miss":
            return MISSING_PEER_IDENTITY
        if scenario == "late_cursor":
            return COMMON_PEER_IDENTITY
        return ""
    if name == "query":
        return _query_value(method, variant, masked)
    if name == "name":
        if is_write:
            return "Updated Theme Name"
        if variant == "rare":
            return THEME_SECOND_NAME
        if variant == "miss":
            return "NoSuch Theme"
        return THEME_COMMON_NAME
    if name == "excludeId":
        return THEME_ID_MISSING
    if name == "excludeHash":
        if variant == "miss":
            return MISSING_DESTINATION
        return COMMON_ANNOUNCE
    if name == "id":
        if variant == "miss":
            return THEME_ID_MISSING if "custom_themes" in tables else OFFLINE_ID_MISSING
        if "custom_themes" in tables:
            if is_write:
                return THEME_ID_SECOND if variant == "rare" else THEME_ID_WRITE
            return THEME_ID_SECOND if variant == "rare" else THEME_ID_COMMON
        if "offline_map_regions" in tables:
            if is_write:
                return OFFLINE_ID_ERROR if variant == "rare" else OFFLINE_ID_WRITE
            return OFFLINE_ID_DEFAULT if variant == "rare" else OFFLINE_ID_READ
        return 999
    if name == "maplibreRegionId":
        if is_write:
            return 101
        if variant == "miss":
            return OFFLINE_ID_MISSING
        return OFFLINE_MAPLIBRE_ID
    if name == "includeArchived":
        if scenario == "null_filter":
            return False
        return True
    if name == "identityHash":
        return _identity(variant)
    if name in ("ownerIdentityHash", "callerIdentityHash"):
        return _identity(variant)
    if name == "localIdentityHash":
        value = _identity(variant)
        if re.search(r"LOWER\s*\(\s*:localIdentityHash\s*\)", masked, re.IGNORECASE):
            return value.upper()
        return value
    if name == "remoteIdentityHash":
        if "blocked_peers" in tables:
            if variant == "miss":
                return MISSING_PEER_IDENTITY
            return peer_identity_hash(8) if variant == "rare" else peer_identity_hash(6)
        return _identity(variant)
    if name == "destinationHash":
        return _destination_value(method, tables, masked, variant)
    if name == "senderHash":
        return _sender_hash_value(variant, tables)
    if name == "peerHash":
        return _peer_hash_value(variant, tables)
    if name == "conversationHash":
        if variant == "miss":
            return MISSING_DESTINATION
        return RARE_CONVERSATION if variant == "rare" else COMMON_CONVERSATION
    if name == "threadId":
        return _thread_value(method, masked_lower, variant)
    if name == "messageId":
        return _message_id_value(method, tables, masked, variant)
    if name == "messageHash":
        if variant == "miss":
            return MISSING_MESSAGE
        return PENDING_RARE_MESSAGE if variant == "rare" else PENDING_COMMON_MESSAGE
    if name == "callAttemptId":
        return _call_attempt_value(method, tables, masked_lower, variant)
    if name == "eventId":
        if variant == "miss":
            return MISSING_EVENT
        value = event_id(9) if variant == "rare" else event_id(0)
        if re.search(r"LOWER\s*\(\s*:eventId\s*\)", masked, re.IGNORECASE):
            return value.upper()
        return value
    if name == "serviceInstanceId":
        if variant == "miss":
            return "missing-service"
        return "svc-current"
    if name == "currentServiceInstanceId":
        return "svc-current"
    if name == "retainedCallAttemptId":
        if variant == "miss":
            return MISSING_CALL
        return CALL_OPEN_COMMON
    if name == "codecProfileCode":
        return 7
    if name == "failureReason":
        return "network failure"
    if name == "outcome":
        return "NOT_CONNECTED"
    if name == "isFavorite":
        return True
    if name == "isPinned":
        return True
    if name == "enabled":
        return False
    if name == "priority":
        return 7
    if name == "progress":
        return 0.5
    if name == "tileCount":
        return 50
    if name == "sizeBytes":
        return 1000
    if name == "mbtilesPath":
        return "/tmp/completed-region.mbtiles"
    if name == "localStylePath":
        return "/tmp/custom-style.json"
    if name == "tileVersion":
        return "v2"
    if name == "version":
        kind = type_by_name.get(name, "")
        if "String" in kind:
            return "v2"
        return 2
    if name == "errorMessage":
        return "fresh network error" if "offline_map_regions" in tables else "fresh error"
    if name == "deliveryMethod":
        return "propagated"
    if name == "sentInterface":
        return "eth2"
    if name == "fieldsJson":
        return '{"updated":true}'
    if name == "reactionsJson":
        return '{"updated":[]}'
    if name == "description":
        return "Updated theme description"
    if name == "nickname":
        return "Updated Nick"
    if name == "notes":
        return "Updated contact notes"
    if name == "tags":
        return "updated-tag"
    if name == "peerName":
        return "Updated Peer Name"
    if name == "title":
        return "Renamed Thread"
    if name == "rootMessageId":
        return message_id(4)
    if name == "displayName":
        if "preferred_propagation_nodes" in tables:
            return "Updated Relay Name"
        return "Updated Identity Name"
    if name == "iconName":
        return "updated-icon"
    if name == "foregroundColor":
        return "#123456"
    if name == "backgroundColor":
        return "#654321"
    if name == "filePath":
        return "/tmp/columba/updated.identity"
    if name == "publicKey":
        return bytes([0x99]) * 64
    if name == "passwordSalt":
        return bytes([0x98]) * 16
    if name == "passwordVerificationHash":
        return bytes([0x97]) * 32
    if name == "encryptedKeyData":
        return bytes([0x91]) * 128
    if name in ("latitude", "longitude"):
        if variant == "miss":
            return 0.0
        if variant == "rare":
            return 42.65 if name == "latitude" else -73.75
        return 40.70 if name == "latitude" else -73.90
    if name == "hops":
        return 2
    if name == "receivingInterface":
        return "wlan0"
    if name == "interfaceType":
        return "tcp"
    if name == "geohashPrefix":
        if variant == "miss":
            return "zzzz"
        return "dr5r" if variant == "rare" else "u4gu"
    if name == "hash":
        if variant == "miss":
            return MISSING_DESTINATION
        return destination_hash(9) if variant == "rare" else destination_hash(0)
    if name == "isFavorite":
        return True
    return None


def resolve_params(
    record: QueryDeclaration,
    profile: Profile,
    scenario: str,
    keyspace: Any | None = None,
    list_sizes: dict[str, int] | None = None,
    fixture_size: int | None = None,
) -> dict[str, Any]:
    """Resolve every SQL named placeholder for one scenario."""
    del keyspace  # Keyspace constants are imported directly; kept for API stability.
    list_sizes = list_sizes or {}
    names = sorted(placeholder_names(record.sql))
    lists = list_parameter_names(record.sql)
    tables = set(sql_tables(record.sql))
    masked = mask_sql_literals(record.sql)
    masked_lower = normalized_sql(masked).lower()
    method = record.method.lower()
    nullable = set(record.nullable_parameters)
    type_by_name = dict(zip(record.parameters, record.parameter_types))
    effective_fixture_size = FIXTURE_SIZES[0] if fixture_size is None else fixture_size
    variant = _variant(scenario)
    resolved_lists = {
        name: _list_value(name, scenario, list_sizes) for name in lists
    }
    resolved: dict[str, Any] = {}
    for name in names:
        if name in lists:
            resolved[name] = resolved_lists[name]
            continue
        if scenario == "null_value" and name in nullable:
            resolved[name] = None
            continue
        resolved[name] = _scalar_value(
            name,
            record,
            profile,
            scenario,
            variant,
            set(parameter_table_context(record.sql, name)),
            masked,
            masked_lower,
            method,
            resolved_lists,
            type_by_name,
            nullable,
            effective_fixture_size,
        )
    return resolved
