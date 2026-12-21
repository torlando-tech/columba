"""Deterministic synthetic SQLite fixtures for Columba query profiles.

Fixtures contain synthetic data only: no personal databases, live peer data or
network payloads.  Matching key cardinality is fixed at 10 rows while unrelated
rows grow with fixture size.  Families keep parent/child rows consistent:
announces with sightings/icons, identities with conversations/messages/threads
and signature evidence, contacts with locations/blocked peers/pending delivery,
and call/peer activity ledger rows.  Every fixture is disposable and built from
the revision's own exported Room schema.
"""

from __future__ import annotations

import sqlite3
from dataclasses import dataclass
from typing import Any, Iterable, Iterator

FIXTURE_VERSION = "room-query-fixtures-v2"
PROFILE_BUDGET_FIXTURE = FIXTURE_VERSION
FIXTURE_SIZES = (1000, 40000)
WRITE_FIXTURE_SIZE = 1000
MATCHING_ROWS = 10
BASE_TIMESTAMP = 2_000_000_000_000
BULK_TIMESTAMP = 0

HIGH_VOLUME_TABLES = frozenset(
    {
        "announces",
        "announce_interface_sightings",
        "peer_icons",
        "peer_identities",
        "local_identities",
        "conversations",
        "messages",
        "message_signature_evidence",
        "threads",
        "contacts",
        "received_locations",
        "peer_activity",
        "peer_activity_events",
        "call_history",
        "call_history_deletions",
        "blocked_peers",
        "pending_delivery_status",
        "preferred_propagation_nodes",
    }
)

FIXTURE_FAMILIES = (
    {
        "name": "announces_icons_sightings",
        "tables": ["announces", "announce_interface_sightings", "peer_icons"],
        "relationships": [
            "sightings reference announce destinationHash",
            "icons optionally reference announce destinationHash",
        ],
    },
    {
        "name": "peers_messages_evidence",
        "tables": [
            "local_identities",
            "peer_identities",
            "conversations",
            "messages",
            "message_signature_evidence",
            "threads",
            "drafts",
        ],
        "relationships": [
            "conversations, messages, threads and drafts share peerHash/identityHash",
            "signature evidence chunks reference message ids and identities",
        ],
    },
    {
        "name": "contacts_locations",
        "tables": ["contacts", "received_locations", "blocked_peers", "pending_delivery_status"],
        "relationships": [
            "locations share sender destination hashes with announces",
            "blocked peers and pending delivery share local identity/peer keys",
        ],
    },
    {
        "name": "activity_ledger",
        "tables": ["peer_activity", "peer_activity_events", "call_history", "call_history_deletions"],
        "relationships": [
            "activity rows keyed by destination hash",
            "call history and deletions share callAttemptId/localIdentityHash",
        ],
    },
    {
        "name": "propagation_interface",
        "tables": ["preferred_propagation_nodes", "interface_first_seen", "rmsp_servers"],
        "relationships": ["preferred relays reference propagation announce destinationHash"],
    },
)

_SALT = {
    "identity": "a1",
    "local_destination": "7d",
    "destination": "d2",
    "peer_identity": "f3",
    "message": "e4",
    "call": "c5",
    "location": "10",
    "event": "ab",
    "thread": "b6",
}


def hash_id(index: int, salt: str) -> str:
    """Deterministic hex identifier ordered by ``index``."""
    return f"{index:08x}" + salt * 12


def destination_hash(index: int) -> str:
    return hash_id(index, _SALT["destination"])


def peer_identity_hash(index: int) -> str:
    return hash_id(index, _SALT["peer_identity"])


def conversation_hash(index: int = 0) -> str:
    return destination_hash(index)


def message_id(index: int) -> str:
    return hash_id(index, _SALT["message"])


def bulk_message_id(index: int) -> str:
    return hash_id(1000 + index, _SALT["message"])


def call_attempt_id(index: int) -> str:
    return hash_id(index, _SALT["call"])


def bulk_call_attempt_id(index: int) -> str:
    return hash_id(1000 + index, _SALT["call"])


def location_id(index: int) -> str:
    return hash_id(index, _SALT["location"])


def event_id(index: int) -> str:
    return hash_id(index, _SALT["event"])


def thread_id(tag: int) -> bytes:
    return bytes([tag]) + bytes.fromhex(_SALT["thread"]) * 7


def bulk_thread_id(index: int) -> bytes:
    return bytes.fromhex(hash_id(index, _SALT["thread"]))[:16]


LOCAL_IDENTITY = hash_id(1, _SALT["identity"])
SECOND_IDENTITY = hash_id(2, _SALT["identity"])
BULK_IDENTITY = hash_id(3, _SALT["identity"])
MISSING_IDENTITY = hash_id(99998, _SALT["identity"])
LOCAL_DESTINATION = hash_id(1, _SALT["local_destination"])
SECOND_DESTINATION = hash_id(2, _SALT["local_destination"])
MISSING_DESTINATION = destination_hash(99999)
MISSING_PEER_IDENTITY = peer_identity_hash(99996)
MISSING_MESSAGE = hash_id(99993, "aa")
MISSING_CALL = call_attempt_id(99994)
MISSING_EVENT = event_id(99995)
MISSING_INTERFACE = "missing-interface"

COMMON_ANNOUNCE = destination_hash(0)
RARE_ANNOUNCE = destination_hash(9)
COMMON_CONVERSATION = conversation_hash(0)
RARE_CONVERSATION = conversation_hash(9)
COMMON_PEER_IDENTITY = peer_identity_hash(0)
RARE_PEER_IDENTITY = peer_identity_hash(9)
COMMON_THREAD = thread_id(1)
ARCHIVED_THREAD = thread_id(2)
EMPTY_THREAD = thread_id(3)
RARE_THREAD = thread_id(4)
RARE_EMPTY_THREAD = thread_id(5)
MISSING_THREAD = thread_id(6)

COMMON_OUTGOING_MESSAGE = message_id(0)
COMMON_PENDING_FILE_MESSAGE = message_id(1)
COMMON_PENDING_MESSAGE = message_id(2)
COMMON_CLAIMED_MESSAGE = message_id(3)
COMMON_EVIDENCE_MESSAGE = message_id(2)
RARE_OUTGOING_MESSAGE = message_id(12)
RARE_PENDING_MESSAGE = message_id(13)
RARE_CLAIMED_MESSAGE = message_id(14)
RARE_EVIDENCE_MESSAGE = message_id(13)

CALL_OPEN_COMMON = call_attempt_id(0)
CALL_RINGING_COMMON = call_attempt_id(1)
CALL_CONNECTED_COMMON = call_attempt_id(2)
CALL_FINALIZED_COMMON = call_attempt_id(3)
CALL_OPEN_RARE = call_attempt_id(100)
CALL_FINALIZED_RARE = call_attempt_id(101)

LOC_COMMON_LATEST = location_id(0)
LOC_COMMON_OLD = location_id(1)
LOC_COMMON_EXPIRED = location_id(2)
LOC_RARE_LATEST = location_id(3)
LOC_RARE_EXPIRED = location_id(4)

PENDING_COMMON_MESSAGE = COMMON_OUTGOING_MESSAGE
PENDING_RARE_MESSAGE = RARE_OUTGOING_MESSAGE

THEME_ID_COMMON = 1
THEME_ID_SECOND = 2
THEME_ID_WRITE = 1
THEME_ID_MISSING = 999
OFFLINE_ID_READ = 1
OFFLINE_ID_DEFAULT = 2
OFFLINE_ID_WRITE = 3
OFFLINE_ID_ERROR = 4
OFFLINE_ID_MISSING = 999
OFFLINE_MAPLIBRE_ID = 100
THEME_COMMON_NAME = "Ocean Theme"
THEME_SECOND_NAME = "Forest Theme"
COMMON_PEER_NAME = "Peer Zero"
RARE_PEER_NAME = "Rare Peer"


@dataclass(frozen=True)
class Keyspace:
    local_identity: str = LOCAL_IDENTITY
    second_identity: str = SECOND_IDENTITY
    bulk_identity: str = BULK_IDENTITY
    missing_identity: str = MISSING_IDENTITY
    local_destination: str = LOCAL_DESTINATION
    second_destination: str = SECOND_DESTINATION
    common_announce: str = COMMON_ANNOUNCE
    rare_announce: str = RARE_ANNOUNCE
    missing_destination: str = MISSING_DESTINATION
    preferred_common: str = destination_hash(2)
    preferred_bulk_start: int = MATCHING_ROWS + 1
    common_conversation: str = COMMON_CONVERSATION
    rare_conversation: str = RARE_CONVERSATION
    common_peer_identity: str = COMMON_PEER_IDENTITY
    rare_peer_identity: str = RARE_PEER_IDENTITY
    missing_peer_identity: str = MISSING_PEER_IDENTITY
    common_blocked_peer: str = destination_hash(5)
    rare_blocked_peer: str = destination_hash(8)
    common_message: str = COMMON_OUTGOING_MESSAGE
    rare_message: str = RARE_OUTGOING_MESSAGE
    common_pending_message: str = COMMON_PENDING_MESSAGE
    rare_pending_message: str = RARE_PENDING_MESSAGE
    common_claimed_message: str = COMMON_CLAIMED_MESSAGE
    rare_claimed_message: str = RARE_CLAIMED_MESSAGE
    common_evidence_message: str = COMMON_EVIDENCE_MESSAGE
    rare_evidence_message: str = RARE_EVIDENCE_MESSAGE
    missing_message: str = MISSING_MESSAGE
    common_open_call: str = CALL_OPEN_COMMON
    rare_open_call: str = CALL_OPEN_RARE
    common_ringing_call: str = CALL_RINGING_COMMON
    common_connected_call: str = CALL_CONNECTED_COMMON
    common_finalized_call: str = CALL_FINALIZED_COMMON
    rare_finalized_call: str = CALL_FINALIZED_RARE
    missing_call: str = MISSING_CALL
    common_thread: bytes = COMMON_THREAD
    archived_thread: bytes = ARCHIVED_THREAD
    empty_thread: bytes = EMPTY_THREAD
    rare_thread: bytes = RARE_THREAD
    rare_empty_thread: bytes = RARE_EMPTY_THREAD
    missing_thread: bytes = MISSING_THREAD
    common_event: str = event_id(0)
    missing_event: str = MISSING_EVENT
    common_pending_hash: str = PENDING_COMMON_MESSAGE
    rare_pending_hash: str = PENDING_RARE_MESSAGE
    common_peer_name: str = COMMON_PEER_NAME
    rare_peer_name: str = RARE_PEER_NAME
    common_location: str = LOC_COMMON_LATEST
    rare_location: str = LOC_RARE_LATEST
    missing_interface: str = MISSING_INTERFACE


KEYSPACE = Keyspace()

MATCHING_TIMESTAMPS = tuple(
    BASE_TIMESTAMP if index < 3 else BASE_TIMESTAMP + 3 if index < 6 else BASE_TIMESTAMP + 6
    for index in range(MATCHING_ROWS)
)


def matching_timestamp(index: int) -> int:
    return MATCHING_TIMESTAMPS[index]


def _public_key(index: int, salt: int = 0x42) -> bytes:
    return bytes([salt]) * 64 + bytes([index & 0xFF]) * 8


def _app_data(index: int) -> bytes:
    return bytes([(index % 251) + 1]) * 48


def _blob(index: int, length: int) -> bytes:
    return bytes([(index % 251) + 1]) * length


def _fixed_announce(index: int) -> dict[str, Any]:
    node_type = "PROPAGATION_NODE" if index in (2, 7, 8) else "NODE" if index == 3 else "PEER"
    aspect = "lxst.telephony" if index in (1, 8) else "lxmf.delivery"
    names = {
        0: COMMON_PEER_NAME,
        1: "Peer One",
        2: "Relay Two",
        3: "Node Three",
        4: "Peer Four",
        5: "Blocked Five",
        6: "Peer Six",
        7: "Relay Seven",
        8: "Rare Relay",
        9: RARE_PEER_NAME,
    }
    computed = SECOND_IDENTITY if index in (8, 9) else LOCAL_IDENTITY
    favorite = 1 if index in (1, 2) else 0
    return {
        "destinationHash": destination_hash(index),
        "peerName": names[index],
        "publicKey": _public_key(index + 1),
        "appData": _app_data(index + 1),
        "hops": 1 + (index % 3),
        "lastSeenTimestamp": matching_timestamp(index),
        "nodeType": node_type,
        "receivingInterface": ("tcp" if index % 2 == 0 else "ble") + "-iface",
        "receivingInterfaceType": "tcp" if index % 2 == 0 else "ble",
        "aspect": aspect,
        "isFavorite": favorite,
        "favoritedTimestamp": BASE_TIMESTAMP - 500 if favorite else None,
        "stampCost": 2 if node_type == "PROPAGATION_NODE" else None,
        "stampCostFlexibility": 4 if node_type == "PROPAGATION_NODE" else None,
        "peeringCost": 1 if node_type == "NODE" else None,
        "propagationTransferLimitKb": 128 if node_type == "PROPAGATION_NODE" else None,
        "computedIdentityHash": computed,
    }


def _bulk_announce(index: int) -> dict[str, Any]:
    node_type = ("PEER", "NODE", "PROPAGATION_NODE")[index % 3]
    flex = 3 if node_type == "PROPAGATION_NODE" and index % 5 != 0 else None
    favorite = 1 if index % 2 == 0 else 0
    interface_type = "tcp" if index % 2 == 0 else "ble"
    return {
        "destinationHash": destination_hash(index),
        "peerName": f"Peer {index}",
        "publicKey": _public_key(index + 1),
        "appData": _app_data(index + 1),
        "hops": 1 + (index % 5),
        "lastSeenTimestamp": BULK_TIMESTAMP,
        "nodeType": node_type,
        "receivingInterface": interface_type + "-iface",
        "receivingInterfaceType": interface_type,
        "aspect": "lxst.telephony" if index % 11 == 0 else "lxmf.delivery",
        "isFavorite": favorite,
        "favoritedTimestamp": BASE_TIMESTAMP - 2000 if favorite else None,
        "stampCost": 3 if node_type == "PROPAGATION_NODE" else None,
        "stampCostFlexibility": flex,
        "peeringCost": 2 if node_type == "NODE" else None,
        "propagationTransferLimitKb": 128 if node_type == "PROPAGATION_NODE" else None,
        "computedIdentityHash": peer_identity_hash(index + 50_000),
    }


ANNOUNCE_COLUMNS = [
    "destinationHash", "peerName", "publicKey", "appData", "hops",
    "lastSeenTimestamp", "nodeType", "receivingInterface", "receivingInterfaceType",
    "aspect", "isFavorite", "favoritedTimestamp", "stampCost",
    "stampCostFlexibility", "peeringCost", "propagationTransferLimitKb",
    "computedIdentityHash",
]
SIGHTING_COLUMNS = [
    "destinationHash", "interfaceType", "receivingInterface", "lastSeenTimestamp", "hops",
]
ICON_COLUMNS = [
    "destinationHash", "iconName", "foregroundColor", "backgroundColor", "updatedTimestamp",
]
PEER_IDENTITY_COLUMNS = ["peerHash", "publicKey", "lastSeenTimestamp"]
LOCAL_IDENTITY_COLUMNS = [
    "identityHash", "displayName", "destinationHash", "filePath", "keyData",
    "encryptedKeyData", "keyEncryptionVersion", "passwordSalt", "passwordVerificationHash",
    "createdTimestamp", "lastUsedTimestamp", "isActive", "iconName",
    "iconForegroundColor", "iconBackgroundColor",
]
CONVERSATION_COLUMNS = [
    "peerHash", "identityHash", "peerName", "peerPublicKey", "lastMessage",
    "lastMessageTimestamp", "unreadCount", "lastSeenTimestamp", "lastMessageThreadId",
]
MESSAGE_COLUMNS = [
    "id", "conversationHash", "identityHash", "content", "timestamp", "isFromMe",
    "status", "isRead", "fieldsJson", "reactionsJson", "deliveryMethod", "errorMessage",
    "replyToMessageId", "receivedHopCount", "receivedInterface", "receivedRssi",
    "receivedSnr", "receivedAt", "sentInterface", "signatureStatus",
    "notificationHandled", "threadId",
]
EVIDENCE_COLUMNS = ["messageId", "identityHash", "chunkIndex", "bytes"]
THREAD_COLUMNS = [
    "threadId", "conversationHash", "identityHash", "rootMessageId", "title",
    "createdAt", "lastActivityAt", "archivedAt",
]
CONTACT_COLUMNS = [
    "destinationHash", "identityHash", "publicKey", "customNickname", "notes", "tags",
    "addedTimestamp", "addedVia", "lastInteractionTimestamp", "isPinned", "status",
    "isMyRelay",
]
LOCATION_COLUMNS = [
    "id", "senderHash", "latitude", "longitude", "accuracy", "timestamp",
    "expiresAt", "receivedAt", "approximateRadius", "appearanceJson",
]
BLOCKED_COLUMNS = [
    "peerHash", "identityHash", "peerIdentityHash", "displayName", "blockedTimestamp",
    "isBlackholeEnabled", "routingAspect",
]
DRAFT_COLUMNS = ["conversationHash", "identityHash", "content", "updatedTimestamp", "threadId"]
PENDING_COLUMNS = ["identityHash", "messageHash", "status", "deliveryMethod", "updatedAt"]
ACTIVITY_COLUMNS = ["destinationHash", "lastReceivedAt", "activityType"]
EVENT_COLUMNS = ["eventId"]
CALL_COLUMNS = [
    "callAttemptId", "localIdentityHash", "remoteIdentityHash", "direction",
    "peerDisplayNameSnapshot", "codecProfileCode", "attemptedAt", "ringingAt",
    "connectedAt", "endedAt", "outcome", "inferredEnding", "failureReason",
    "serviceInstanceId",
]
CALL_DELETION_COLUMNS = ["callAttemptId", "localIdentityHash", "deletedAt"]
PREFERRED_COLUMNS = [
    "destinationHash", "priority", "networkRestriction", "enabled", "displayName",
    "publicKey", "lastFailureCode", "lastFailureExplanation", "lastFailureAt",
]
INTERFACE_COLUMNS = ["interfaceId", "firstSeenTimestamp"]
RMSP_COLUMNS = [
    "destinationHash", "serverName", "publicKey", "coverageGeohashes", "minZoom",
    "maxZoom", "formats", "layers", "dataUpdatedTimestamp", "dataSize", "version",
    "lastSeenTimestamp", "hops",
]
OFFLINE_COLUMNS = [
    "id", "name", "centerLatitude", "centerLongitude", "radiusKm", "minZoom",
    "maxZoom", "status", "mbtilesPath", "tileCount", "sizeBytes", "downloadProgress",
    "errorMessage", "createdAt", "completedAt", "source", "tileVersion",
    "maplibreRegionId", "localStylePath", "isDefault",
]
THEME_COLUMNS = [
    "id", "name", "description", "createdTimestamp", "modifiedTimestamp", "baseTheme",
    "seedPrimary", "seedSecondary", "seedTertiary", "lightPrimary", "lightOnPrimary",
    "lightPrimaryContainer", "lightOnPrimaryContainer", "lightSecondary",
    "lightOnSecondary", "lightSecondaryContainer", "lightOnSecondaryContainer",
    "lightTertiary", "lightOnTertiary", "lightTertiaryContainer",
    "lightOnTertiaryContainer", "darkPrimary", "darkOnPrimary", "darkPrimaryContainer",
    "darkOnPrimaryContainer", "darkSecondary", "darkOnSecondary",
    "darkSecondaryContainer", "darkOnSecondaryContainer", "darkTertiary",
    "darkOnTertiary", "darkTertiaryContainer", "darkOnTertiaryContainer",
    "extendedColorsJson", "isBuiltIn",
]


def _type_default(sql_type: str) -> Any:
    upper = sql_type.upper()
    if "INT" in upper:
        return 0
    if "REAL" in upper or "FLOA" in upper or "DOUB" in upper:
        return 0.0
    if "BLOB" in upper:
        return b""
    return ""


class FixtureWriter:
    """Insert fixture rows; supply SQLite defaults for unlisted NOT NULL columns."""

    def __init__(self, connection: sqlite3.Connection) -> None:
        self.connection = connection
        self._table_info: dict[str, list[tuple[Any, ...]] | None] = {}
        self.counts: dict[str, int] = {}

    def info(self, table: str) -> list[tuple[Any, ...]] | None:
        if table not in self._table_info:
            rows = self.connection.execute(f"PRAGMA table_info(`{table}`)").fetchall()
            self._table_info[table] = rows or None
        return self._table_info[table]

    def insert(
        self, table: str, desired_columns: list[str], rows: Iterable[dict[str, Any]]
    ) -> int:
        info = self.info(table)
        if info is None:
            return 0
        actual = [str(row[1]) for row in info]
        selected = [column for column in desired_columns if column in actual]
        if not selected:
            return 0
        extras: list[str] = []
        for row in info:
            name, sql_type, notnull, default, pk = str(row[1]), str(row[2]), row[3], row[4], row[5]
            if name in selected:
                continue
            if not notnull or default is not None:
                continue
            if pk and "INT" in sql_type.upper():
                continue  # SQLite auto-assigns INTEGER PRIMARY KEY rowids.
            extras.append(name)
        columns = selected + extras
        quoted = ",".join(f"`{name}`" for name in columns)
        placeholders = ",".join("?" for _ in columns)
        sql = f"INSERT INTO `{table}` ({quoted}) VALUES ({placeholders})"
        inserted = 0
        for row in rows:
            values = [row.get(column) for column in selected]
            values.extend(_type_default(str(info[actual.index(name)][2])) for name in extras)
            try:
                self.connection.execute(sql, values)
            except sqlite3.Error as exc:
                raise sqlite3.Error(f"fixture insert failed for {table}: {exc}") from exc
            inserted += 1
        self.counts[table] = self.counts.get(table, 0) + inserted
        return inserted


def _local_identity_rows() -> list[dict[str, Any]]:
    rows = []
    for identity, display, dest, active, icon in (
        (LOCAL_IDENTITY, "Primary Identity", LOCAL_DESTINATION, 1, "mesh-icon"),
        (SECOND_IDENTITY, "Backup Identity", SECOND_DESTINATION, 0, "backup-icon"),
        (BULK_IDENTITY, "Bulk Identity", destination_hash(3), 0, "bulk-icon"),
    ):
        rows.append(
            {
                "identityHash": identity,
                "displayName": display,
                "destinationHash": dest,
                "filePath": f"/tmp/columba/{identity}.identity",
                "keyData": _blob(1, 64),
                "encryptedKeyData": None,
                "keyEncryptionVersion": 0,
                "passwordSalt": None,
                "passwordVerificationHash": None,
                "createdTimestamp": BASE_TIMESTAMP - 100_000,
                "lastUsedTimestamp": BASE_TIMESTAMP - 500,
                "isActive": active,
                "iconName": icon,
                "iconForegroundColor": "#1F4E79",
                "iconBackgroundColor": "#FFFFFF",
            }
        )
    return rows


def _conversation_row(index: int, identity: str | None = None) -> dict[str, Any]:
    name = {0: COMMON_PEER_NAME, 9: RARE_PEER_NAME}.get(index, f"Peer {index}")
    fixed = index < MATCHING_ROWS
    timestamp = matching_timestamp(index) if fixed else BULK_TIMESTAMP
    return {
        "peerHash": conversation_hash(index),
        "identityHash": identity or LOCAL_IDENTITY,
        "peerName": name,
        "peerPublicKey": _public_key(index + 1),
        "lastMessage": f"Message {index}",
        "lastMessageTimestamp": timestamp,
        "unreadCount": 1 if index in (0, 1) else 0,
        "lastSeenTimestamp": timestamp,
        "lastMessageThreadId": COMMON_THREAD if index == 0 else EMPTY_THREAD if index == 1 else bulk_thread_id(index) if not fixed else None,
    }


def _rare_conversation_row() -> dict[str, Any]:
    return {
        "peerHash": RARE_CONVERSATION,
        "identityHash": SECOND_IDENTITY,
        "peerName": RARE_PEER_NAME,
        "peerPublicKey": _public_key(9, 0x69),
        "lastMessage": "Rare pending",
        "lastMessageTimestamp": BASE_TIMESTAMP + 101,
        "unreadCount": 1,
        "lastSeenTimestamp": BASE_TIMESTAMP + 101,
        "lastMessageThreadId": None,
    }


def _message_row(*, id: str, conversation: str, identity: str, content: str, timestamp: int,
                 thread: bytes | None, is_from_me: int, status: str, is_read: int,
                 notification_handled: int, signature_status: str,
                 fields: str | None = None, reactions: str | None = None,
                 delivery: str | None = None, error: str | None = None,
                 sent_interface: str | None = None, received: bool = True,
                 reply_to: str | None = None) -> dict[str, Any]:
    return {
        "id": id,
        "conversationHash": conversation,
        "identityHash": identity,
        "content": content,
        "timestamp": timestamp,
        "isFromMe": is_from_me,
        "status": status,
        "isRead": is_read,
        "fieldsJson": fields,
        "reactionsJson": reactions,
        "deliveryMethod": delivery,
        "errorMessage": error,
        "replyToMessageId": reply_to,
        "receivedHopCount": 2 if received else None,
        "receivedInterface": "tcp-iface" if received else None,
        "receivedRssi": -55.0 if received else None,
        "receivedSnr": 7.5 if received else None,
        "receivedAt": timestamp if received else None,
        "sentInterface": sent_interface,
        "signatureStatus": signature_status,
        "notificationHandled": notification_handled,
        "threadId": thread,
    }


def _common_messages() -> list[dict[str, Any]]:
    out: list[dict[str, Any]] = []
    for index in range(12):
        ts = BASE_TIMESTAMP + index
        thread = COMMON_THREAD if 3 <= index <= 8 else ARCHIVED_THREAD if 9 <= index <= 11 else None
        if index == 0:
            out.append(_message_row(
                id=message_id(0), conversation=COMMON_CONVERSATION, identity=LOCAL_IDENTITY,
                content="Sent hello", timestamp=ts, thread=None, is_from_me=1, status="sent",
                is_read=1, notification_handled=0, signature_status="VERIFIED",
                fields='{"old":true}', reactions='{"old":[]}', delivery="tcp",
                error="legacy error", sent_interface="eth0", received=False,
            ))
        elif index == 1:
            out.append(_message_row(
                id=message_id(1), conversation=COMMON_CONVERSATION, identity=LOCAL_IDENTITY,
                content="Outgoing file", timestamp=ts, thread=None, is_from_me=1, status="pending",
                is_read=1, notification_handled=1, signature_status="VERIFIED",
                fields='{"type":"pending_file_notification","transferId":"tx-1"}',
                delivery="tcp", sent_interface="eth0", received=False,
            ))
        elif index == 2:
            out.append(_message_row(
                id=message_id(2), conversation=COMMON_CONVERSATION, identity=LOCAL_IDENTITY,
                content="Hello World", timestamp=ts, thread=None, is_from_me=0, status="received",
                is_read=0, notification_handled=0, signature_status="SOURCE_UNKNOWN",
            ))
        elif index == 3:
            out.append(_message_row(
                id=message_id(3), conversation=COMMON_CONVERSATION, identity=LOCAL_IDENTITY,
                content="Thread pending", timestamp=ts, thread=COMMON_THREAD, is_from_me=0,
                status="received", is_read=1, notification_handled=1,
                signature_status="SOURCE_UNKNOWN", reply_to=message_id(2),
            ))
        elif index == 4:
            out.append(_message_row(
                id=message_id(4), conversation=COMMON_CONVERSATION, identity=LOCAL_IDENTITY,
                content="Thread unread", timestamp=ts, thread=COMMON_THREAD, is_from_me=0,
                status="received", is_read=0, notification_handled=1, signature_status="VERIFIED",
            ))
        elif index == 5:
            out.append(_message_row(
                id=message_id(5), conversation=COMMON_CONVERSATION, identity=LOCAL_IDENTITY,
                content="Thread sent", timestamp=ts, thread=COMMON_THREAD, is_from_me=1,
                status="delivered", is_read=1, notification_handled=1, signature_status="VERIFIED",
                delivery="propagated", sent_interface="eth0", received=False,
            ))
        elif index == 6:
            out.append(_message_row(
                id=message_id(6), conversation=COMMON_CONVERSATION, identity=LOCAL_IDENTITY,
                content="Thread read", timestamp=ts, thread=COMMON_THREAD, is_from_me=0,
                status="received", is_read=1, notification_handled=1, signature_status="VERIFIED",
            ))
        elif index == 7:
            out.append(_message_row(
                id=message_id(7), conversation=COMMON_CONVERSATION, identity=LOCAL_IDENTITY,
                content="Thread unverified", timestamp=ts, thread=COMMON_THREAD, is_from_me=0,
                status="received", is_read=1, notification_handled=1, signature_status="UNVERIFIED",
            ))
        elif index == 8:
            out.append(_message_row(
                id=message_id(8), conversation=COMMON_CONVERSATION, identity=LOCAL_IDENTITY,
                content="Thread propagated", timestamp=ts, thread=COMMON_THREAD, is_from_me=1,
                status="propagated", is_read=1, notification_handled=1, signature_status="VERIFIED",
                delivery="propagated", sent_interface="eth0", received=False,
            ))
        elif index == 9:
            out.append(_message_row(
                id=message_id(9), conversation=COMMON_CONVERSATION, identity=LOCAL_IDENTITY,
                content="Archived read", timestamp=ts, thread=ARCHIVED_THREAD, is_from_me=0,
                status="received", is_read=1, notification_handled=1, signature_status="VERIFIED",
            ))
        elif index == 10:
            out.append(_message_row(
                id=message_id(10), conversation=COMMON_CONVERSATION, identity=LOCAL_IDENTITY,
                content="Archived unread", timestamp=ts, thread=ARCHIVED_THREAD, is_from_me=0,
                status="received", is_read=0, notification_handled=1, signature_status="VERIFIED",
            ))
        else:
            out.append(_message_row(
                id=message_id(11), conversation=COMMON_CONVERSATION, identity=LOCAL_IDENTITY,
                content="Archived sent", timestamp=ts, thread=ARCHIVED_THREAD, is_from_me=1,
                status="delivered", is_read=1, notification_handled=1, signature_status="VERIFIED",
                delivery="propagated", sent_interface="eth0", received=False,
            ))
    return out


def _rare_messages() -> list[dict[str, Any]]:
    return [
        _message_row(
            id=message_id(12), conversation=RARE_CONVERSATION, identity=SECOND_IDENTITY,
            content="Rare outgoing", timestamp=BASE_TIMESTAMP + 100, thread=RARE_THREAD,
            is_from_me=1, status="sent", is_read=1, notification_handled=1,
            signature_status="VERIFIED", fields='{"type":"pending_file_notification","transferId":"rare-tx"}',
            delivery="udp", error="rare error", sent_interface="eth1", received=False,
        ),
        _message_row(
            id=message_id(13), conversation=RARE_CONVERSATION, identity=SECOND_IDENTITY,
            content="Rare pending", timestamp=BASE_TIMESTAMP + 101, thread=RARE_THREAD,
            is_from_me=0, status="received", is_read=0, notification_handled=0,
            signature_status="SOURCE_UNKNOWN",
        ),
        _message_row(
            id=message_id(14), conversation=RARE_CONVERSATION, identity=SECOND_IDENTITY,
            content="Rare claimed", timestamp=BASE_TIMESTAMP + 102, thread=None,
            is_from_me=0, status="received", is_read=0, notification_handled=1,
            signature_status="VERIFIED",
        ),
    ]


def _bulk_message_row(index: int) -> dict[str, Any]:
    is_from_me = 1 if index % 2 == 0 else 0
    return _message_row(
        id=bulk_message_id(index),
        conversation=conversation_hash(index),
        identity=LOCAL_IDENTITY,
        content=f"Bulk message {index}",
        timestamp=BULK_TIMESTAMP,
        thread=bulk_thread_id(index),
        is_from_me=is_from_me,
        status="delivered" if is_from_me else "received",
        is_read=1,
        notification_handled=1,
        signature_status="VERIFIED",
        delivery="propagated" if is_from_me else None,
        sent_interface="eth0" if is_from_me else None,
        received=not bool(is_from_me),
    )


def _contact_row(index: int, identity: str) -> dict[str, Any]:
    return {
        "destinationHash": destination_hash(index),
        "identityHash": identity,
        "publicKey": _public_key(index + 1, 0x77),
        "customNickname": "Alice" if index == 0 else f"Contact {index}",
        "notes": "Synthetic note" if index % 3 == 0 else None,
        "tags": "mesh;friend" if index % 4 == 0 else None,
        "addedTimestamp": BASE_TIMESTAMP - 50_000 + index,
        "addedVia": "manual" if index % 2 == 0 else "announce",
        "lastInteractionTimestamp": BASE_TIMESTAMP - 30_000 + index,
        "isPinned": 1 if index % 7 == 0 and index != 0 else 0,
        "status": "PENDING" if index % 5 == 0 and index >= MATCHING_ROWS else "ACTIVE",
        "isMyRelay": 1 if index == 2 else 0,
    }


def _rare_contacts() -> list[dict[str, Any]]:
    return [
        {
            "destinationHash": destination_hash(8),
            "identityHash": SECOND_IDENTITY,
            "publicKey": _public_key(8, 0x79),
            "customNickname": "Rare Relay",
            "notes": "Rare relay note",
            "tags": "rare;relay",
            "addedTimestamp": BASE_TIMESTAMP - 40_000,
            "addedVia": "manual",
            "lastInteractionTimestamp": BASE_TIMESTAMP - 2500,
            "isPinned": 0,
            "status": "ACTIVE",
            "isMyRelay": 1,
        },
        {
            "destinationHash": destination_hash(9),
            "identityHash": SECOND_IDENTITY,
            "publicKey": _public_key(9, 0x79),
            "customNickname": "Rare Peer",
            "notes": "Rare peer note",
            "tags": "rare",
            "addedTimestamp": BASE_TIMESTAMP - 39_000,
            "addedVia": "announce",
            "lastInteractionTimestamp": BASE_TIMESTAMP - 2400,
            "isPinned": 1,
            "status": "ACTIVE",
            "isMyRelay": 0,
        },
    ]


def _blocked_row(identity: str, peer_hash: str, enabled: int, peer_identity: str | None, ts: int) -> dict[str, Any]:
    return {
        "peerHash": peer_hash,
        "identityHash": identity,
        "peerIdentityHash": peer_identity,
        "displayName": "Blocked Peer",
        "blockedTimestamp": ts,
        "isBlackholeEnabled": enabled,
        "routingAspect": "lxmf.delivery",
    }


def _call_row(*, attempt: str, local: str, remote: str, direction: str, attempted: int,
              ringing: int | None, connected: int | None, ended: int | None,
              outcome: str | None, service: str = "svc-current",
              codec: int | None = None, failure: str | None = None,
              snapshot: str = "Common Call") -> dict[str, Any]:
    return {
        "callAttemptId": attempt,
        "localIdentityHash": local,
        "remoteIdentityHash": remote,
        "direction": direction,
        "peerDisplayNameSnapshot": snapshot,
        "codecProfileCode": codec,
        "attemptedAt": attempted,
        "ringingAt": ringing,
        "connectedAt": connected,
        "endedAt": ended,
        "outcome": outcome,
        "inferredEnding": 0,
        "failureReason": failure,
        "serviceInstanceId": service,
    }


CALL_CONNECTED_RARE = call_attempt_id(102)


def populate_fixture(connection: sqlite3.Connection, size: int, *, analyze: bool = False) -> dict[str, int]:
    """Populate all fixture families consistently; missing tables are skipped."""
    if size < MATCHING_ROWS:
        raise ValueError(f"fixture size {size} must include at least {MATCHING_ROWS} matching rows")
    writer = FixtureWriter(connection)

    writer.insert("local_identities", LOCAL_IDENTITY_COLUMNS, _local_identity_rows())

    announces = lambda: (_fixed_announce(i) for i in range(MATCHING_ROWS))
    if writer.info("announces"):
        writer.insert("announces", ANNOUNCE_COLUMNS, announces())
        writer.insert("announces", ANNOUNCE_COLUMNS, (_bulk_announce(i) for i in range(MATCHING_ROWS, size)))
    if writer.info("announce_interface_sightings"):
        def sightings() -> Iterator[dict[str, Any]]:
            for i in range(MATCHING_ROWS):
                yield {"destinationHash": destination_hash(i), "interfaceType": "tcp",
                       "receivingInterface": "eth0", "lastSeenTimestamp": BASE_TIMESTAMP + 500, "hops": 1}
                yield {"destinationHash": destination_hash(i), "interfaceType": "ble",
                       "receivingInterface": None if i % 3 == 0 else "ble0", "lastSeenTimestamp": BULK_TIMESTAMP, "hops": 2}
            for i in range(MATCHING_ROWS, size):
                yield {"destinationHash": destination_hash(i), "interfaceType": "tcp",
                       "receivingInterface": "eth0", "lastSeenTimestamp": BULK_TIMESTAMP, "hops": 1}
                yield {"destinationHash": destination_hash(i), "interfaceType": "ble",
                       "receivingInterface": "ble0", "lastSeenTimestamp": BULK_TIMESTAMP, "hops": 2}
        writer.insert("announce_interface_sightings", SIGHTING_COLUMNS, sightings())
    if writer.info("peer_icons"):
        def icons() -> Iterator[dict[str, Any]]:
            for i in range(MATCHING_ROWS):
                if i in (0, 2, 8, 9):
                    yield {"destinationHash": destination_hash(i), "iconName": f"icon-{i}",
                           "foregroundColor": "#2B6CB0", "backgroundColor": "#FFFFFF",
                           "updatedTimestamp": BASE_TIMESTAMP + i}
            for i in range(MATCHING_ROWS, size):
                if i % 4 == 0:
                    yield {"destinationHash": destination_hash(i), "iconName": f"icon-{i % 5}",
                           "foregroundColor": "#805AD5", "backgroundColor": "#FFFFFF",
                           "updatedTimestamp": BULK_TIMESTAMP}
        writer.insert("peer_icons", ICON_COLUMNS, icons())
    if writer.info("peer_identities"):
        def peer_identities() -> Iterator[dict[str, Any]]:
            for i in range(MATCHING_ROWS):
                yield {"peerHash": peer_identity_hash(i), "publicKey": _public_key(i + 1, 0x61),
                       "lastSeenTimestamp": BASE_TIMESTAMP + i}
            for i in range(MATCHING_ROWS, size):
                yield {"peerHash": peer_identity_hash(i), "publicKey": _public_key(i + 1, 0x61),
                       "lastSeenTimestamp": BULK_TIMESTAMP}
        writer.insert("peer_identities", PEER_IDENTITY_COLUMNS, peer_identities())

    if writer.info("conversations"):
        writer.insert("conversations", CONVERSATION_COLUMNS,
                      (_conversation_row(i) for i in range(MATCHING_ROWS)))
        writer.insert("conversations", CONVERSATION_COLUMNS, [_rare_conversation_row()])
        writer.insert("conversations", CONVERSATION_COLUMNS,
                      (_conversation_row(i) for i in range(MATCHING_ROWS, size)))

    if writer.info("messages"):
        writer.insert("messages", MESSAGE_COLUMNS, _common_messages())
        writer.insert("messages", MESSAGE_COLUMNS, _rare_messages())
        writer.insert("messages", MESSAGE_COLUMNS, (_bulk_message_row(i) for i in range(MATCHING_ROWS, size)))

    if writer.info("message_signature_evidence"):
        def evidence() -> Iterator[dict[str, Any]]:
            for chunk, length in enumerate((100, 120, 80)):
                yield {"messageId": COMMON_PENDING_MESSAGE, "identityHash": LOCAL_IDENTITY,
                       "chunkIndex": chunk, "bytes": bytes([0x21 + chunk]) * length}
            yield {"messageId": COMMON_CLAIMED_MESSAGE, "identityHash": LOCAL_IDENTITY,
                   "chunkIndex": 0, "bytes": bytes([0x31]) * 64}
            yield {"messageId": RARE_OUTGOING_MESSAGE, "identityHash": SECOND_IDENTITY,
                   "chunkIndex": 0, "bytes": bytes([0x61]) * 48}
            yield {"messageId": RARE_PENDING_MESSAGE, "identityHash": SECOND_IDENTITY,
                   "chunkIndex": 0, "bytes": bytes([0x41]) * 64}
            for i in range(MATCHING_ROWS, size):
                yield {"messageId": bulk_message_id(i), "identityHash": LOCAL_IDENTITY,
                       "chunkIndex": 0, "bytes": bytes([0x51]) * 32}
        writer.insert("message_signature_evidence", EVIDENCE_COLUMNS, evidence())

    if writer.info("threads"):
        fixed_threads = [
            {"threadId": COMMON_THREAD, "conversationHash": COMMON_CONVERSATION, "identityHash": LOCAL_IDENTITY,
             "rootMessageId": message_id(3), "title": "Old thread", "createdAt": BASE_TIMESTAMP + 3,
             "lastActivityAt": BASE_TIMESTAMP + 8, "archivedAt": BASE_TIMESTAMP - 50},
            {"threadId": ARCHIVED_THREAD, "conversationHash": COMMON_CONVERSATION, "identityHash": LOCAL_IDENTITY,
             "rootMessageId": message_id(9), "title": "Archived thread", "createdAt": BASE_TIMESTAMP + 9,
             "lastActivityAt": BASE_TIMESTAMP + 11, "archivedAt": BASE_TIMESTAMP - 100},
            {"threadId": EMPTY_THREAD, "conversationHash": COMMON_CONVERSATION, "identityHash": LOCAL_IDENTITY,
             "rootMessageId": None, "title": None, "createdAt": BASE_TIMESTAMP, "lastActivityAt": BASE_TIMESTAMP,
             "archivedAt": None},
            {"threadId": RARE_THREAD, "conversationHash": RARE_CONVERSATION, "identityHash": SECOND_IDENTITY,
             "rootMessageId": message_id(13), "title": "Rare thread", "createdAt": BASE_TIMESTAMP + 100,
             "lastActivityAt": BASE_TIMESTAMP + 101, "archivedAt": None},
            {"threadId": RARE_EMPTY_THREAD, "conversationHash": RARE_CONVERSATION, "identityHash": SECOND_IDENTITY,
             "rootMessageId": None, "title": None, "createdAt": BASE_TIMESTAMP + 90,
             "lastActivityAt": BASE_TIMESTAMP + 90, "archivedAt": None},
        ]
        writer.insert("threads", THREAD_COLUMNS, fixed_threads)
        def bulk_threads() -> Iterator[dict[str, Any]]:
            for i in range(MATCHING_ROWS, size):
                yield {"threadId": bulk_thread_id(i), "conversationHash": conversation_hash(i),
                       "identityHash": LOCAL_IDENTITY, "rootMessageId": bulk_message_id(i),
                       "title": f"Thread {i}" if i % 9 == 0 else None, "createdAt": BULK_TIMESTAMP,
                       "lastActivityAt": BULK_TIMESTAMP, "archivedAt": None}
        writer.insert("threads", THREAD_COLUMNS, bulk_threads())

    if writer.info("drafts"):
        writer.insert("drafts", DRAFT_COLUMNS, [
            {"conversationHash": COMMON_CONVERSATION, "identityHash": LOCAL_IDENTITY,
             "content": "Draft reply", "updatedTimestamp": BASE_TIMESTAMP + 20, "threadId": COMMON_THREAD},
            {"conversationHash": RARE_CONVERSATION, "identityHash": SECOND_IDENTITY,
             "content": "Rare draft", "updatedTimestamp": BASE_TIMESTAMP + 120, "threadId": RARE_THREAD},
        ])

    if writer.info("contacts"):
        writer.insert("contacts", CONTACT_COLUMNS, (_contact_row(i, LOCAL_IDENTITY) for i in range(MATCHING_ROWS)))
        writer.insert("contacts", CONTACT_COLUMNS, _rare_contacts())
        writer.insert("contacts", CONTACT_COLUMNS,
                      (_contact_row(i, LOCAL_IDENTITY) for i in range(MATCHING_ROWS, size) if i % 2 == 0))

    if writer.info("received_locations"):
        def fixed_locations() -> Iterator[dict[str, Any]]:
            yield {"id": LOC_COMMON_LATEST, "senderHash": destination_hash(0), "latitude": 40.70,
                   "longitude": -73.90, "accuracy": 12.5, "timestamp": BASE_TIMESTAMP + 10,
                   "expiresAt": None, "receivedAt": BASE_TIMESTAMP + 11, "approximateRadius": 0,
                   "appearanceJson": '{"shape":"circle"}'}
            yield {"id": LOC_COMMON_OLD, "senderHash": destination_hash(0), "latitude": 40.72,
                   "longitude": -73.92, "accuracy": 50.0, "timestamp": BASE_TIMESTAMP + 1,
                   "expiresAt": None, "receivedAt": BASE_TIMESTAMP + 2, "approximateRadius": 0,
                   "appearanceJson": None}
            yield {"id": LOC_COMMON_EXPIRED, "senderHash": destination_hash(0), "latitude": 40.71,
                   "longitude": -73.91, "accuracy": 25.0, "timestamp": BASE_TIMESTAMP + 5,
                   "expiresAt": BASE_TIMESTAMP - 1000, "receivedAt": BASE_TIMESTAMP + 6,
                   "approximateRadius": 0, "appearanceJson": None}
            yield {"id": LOC_RARE_LATEST, "senderHash": destination_hash(9), "latitude": 41.0,
                   "longitude": -74.0, "accuracy": 15.0, "timestamp": BASE_TIMESTAMP + 20,
                   "expiresAt": None, "receivedAt": BASE_TIMESTAMP + 21, "approximateRadius": 0,
                   "appearanceJson": None}
            yield {"id": LOC_RARE_EXPIRED, "senderHash": destination_hash(9), "latitude": 41.01,
                   "longitude": -74.01, "accuracy": 20.0, "timestamp": BASE_TIMESTAMP + 8,
                   "expiresAt": BASE_TIMESTAMP - 500, "receivedAt": BASE_TIMESTAMP + 9,
                   "approximateRadius": 0, "appearanceJson": None}
            for i in range(1, MATCHING_ROWS):
                yield {"id": location_id(10 + i), "senderHash": destination_hash(i),
                       "latitude": 40.0 + i * 0.01, "longitude": -73.0 - i * 0.01,
                       "accuracy": 10.0 + i, "timestamp": BASE_TIMESTAMP + 100 + i,
                       "expiresAt": None, "receivedAt": BASE_TIMESTAMP + 101 + i,
                       "approximateRadius": 0, "appearanceJson": None}
        writer.insert("received_locations", LOCATION_COLUMNS, fixed_locations())
        def bulk_locations() -> Iterator[dict[str, Any]]:
            for i in range(MATCHING_ROWS, size):
                yield {"id": location_id(1000 + i), "senderHash": destination_hash(i),
                       "latitude": 40.0 + (i % 500) * 0.001, "longitude": -73.0 - (i % 500) * 0.001,
                       "accuracy": 8.0 + (i % 20), "timestamp": BULK_TIMESTAMP, "expiresAt": None,
                       "receivedAt": BULK_TIMESTAMP, "approximateRadius": 0, "appearanceJson": None}
        writer.insert("received_locations", LOCATION_COLUMNS, bulk_locations())

    if writer.info("blocked_peers"):
        fixed_blocked = [
            _blocked_row(LOCAL_IDENTITY, destination_hash(5), 1, None, BASE_TIMESTAMP - 100),
            _blocked_row(LOCAL_IDENTITY, destination_hash(6), 1, peer_identity_hash(6), BASE_TIMESTAMP - 200),
            _blocked_row(SECOND_IDENTITY, destination_hash(8), 1, peer_identity_hash(8), BASE_TIMESTAMP - 300),
        ]
        writer.insert("blocked_peers", BLOCKED_COLUMNS, fixed_blocked)
        def bulk_blocked() -> Iterator[dict[str, Any]]:
            for i in range(MATCHING_ROWS, size):
                if i % 3 == 0:
                    yield _blocked_row(LOCAL_IDENTITY, destination_hash(i), 1 if i % 2 == 0 else 0,
                                       peer_identity_hash(i) if i % 4 == 0 else None, BULK_TIMESTAMP)
        writer.insert("blocked_peers", BLOCKED_COLUMNS, bulk_blocked())

    if writer.info("pending_delivery_status"):
        writer.insert("pending_delivery_status", PENDING_COLUMNS, [
            {"identityHash": LOCAL_IDENTITY, "messageHash": COMMON_OUTGOING_MESSAGE,
             "status": "pending", "deliveryMethod": "tcp", "updatedAt": BASE_TIMESTAMP + 30},
            {"identityHash": SECOND_IDENTITY, "messageHash": RARE_OUTGOING_MESSAGE,
             "status": "pending", "deliveryMethod": "udp", "updatedAt": BASE_TIMESTAMP + 130},
        ])
        def bulk_pending() -> Iterator[dict[str, Any]]:
            for i in range(MATCHING_ROWS, size):
                yield {"identityHash": LOCAL_IDENTITY, "messageHash": bulk_message_id(i),
                       "status": "delivered", "deliveryMethod": "propagated", "updatedAt": BULK_TIMESTAMP}
        writer.insert("pending_delivery_status", PENDING_COLUMNS, bulk_pending())

    if writer.info("peer_activity"):
        writer.insert("peer_activity", ACTIVITY_COLUMNS, [
            {"destinationHash": destination_hash(i), "lastReceivedAt": BASE_TIMESTAMP - 1000,
             "activityType": "location"} for i in range(MATCHING_ROWS)
        ])
        writer.insert("peer_activity", ACTIVITY_COLUMNS,
                      ({"destinationHash": destination_hash(i), "lastReceivedAt": BULK_TIMESTAMP,
                        "activityType": "message" if i % 2 == 0 else "location"}
                       for i in range(MATCHING_ROWS, size)))
    if writer.info("peer_activity_events"):
        writer.insert("peer_activity_events", EVENT_COLUMNS,
                      ({"eventId": event_id(i)} for i in range(size)))

    if writer.info("call_history"):
        fixed_calls = [
            _call_row(attempt=CALL_OPEN_COMMON, local=LOCAL_IDENTITY, remote=LOCAL_IDENTITY,
                      direction="OUTGOING", attempted=BASE_TIMESTAMP, ringing=None,
                      connected=None, ended=None, outcome=None, snapshot="Common Call"),
            _call_row(attempt=CALL_RINGING_COMMON, local=LOCAL_IDENTITY, remote=LOCAL_IDENTITY,
                      direction="OUTGOING", attempted=BASE_TIMESTAMP, ringing=BASE_TIMESTAMP + 5,
                      connected=None, ended=None, outcome=None, snapshot="Ringing Call"),
            _call_row(attempt=CALL_CONNECTED_COMMON, local=LOCAL_IDENTITY, remote=LOCAL_IDENTITY,
                      direction="OUTGOING", attempted=BASE_TIMESTAMP, ringing=BASE_TIMESTAMP + 5,
                      connected=BASE_TIMESTAMP + 20, ended=None, outcome=None, snapshot="Connected Call"),
            _call_row(attempt=CALL_FINALIZED_COMMON, local=LOCAL_IDENTITY, remote=LOCAL_IDENTITY,
                      direction="OUTGOING", attempted=BASE_TIMESTAMP, ringing=BASE_TIMESTAMP + 5,
                      connected=BASE_TIMESTAMP + 20, ended=BASE_TIMESTAMP + 30,
                      outcome="CONNECTED_ENDED", service="svc-stable", snapshot="Finished Call"),
            _call_row(attempt=CALL_OPEN_RARE, local=SECOND_IDENTITY, remote=SECOND_IDENTITY,
                      direction="OUTGOING", attempted=BASE_TIMESTAMP + 10, ringing=None,
                      connected=None, ended=None, outcome=None, snapshot="Rare Call"),
            _call_row(attempt=CALL_CONNECTED_RARE, local=SECOND_IDENTITY, remote=SECOND_IDENTITY,
                      direction="OUTGOING", attempted=BASE_TIMESTAMP + 10, ringing=BASE_TIMESTAMP + 15,
                      connected=BASE_TIMESTAMP + 30, ended=None, outcome=None, snapshot="Rare Connected"),
            _call_row(attempt=CALL_FINALIZED_RARE, local=SECOND_IDENTITY, remote=SECOND_IDENTITY,
                      direction="OUTGOING", attempted=BASE_TIMESTAMP + 10, ringing=BASE_TIMESTAMP + 15,
                      connected=BASE_TIMESTAMP + 30, ended=BASE_TIMESTAMP + 40,
                      outcome="CONNECTED_ENDED", service="svc-stable", snapshot="Rare Finished"),
        ]
        writer.insert("call_history", CALL_COLUMNS, fixed_calls)
        def bulk_calls() -> Iterator[dict[str, Any]]:
            for i in range(MATCHING_ROWS, size):
                yield _call_row(
                    attempt=bulk_call_attempt_id(i), local=LOCAL_IDENTITY, remote=LOCAL_IDENTITY,
                    direction="OUTGOING" if i % 2 == 0 else "INCOMING", attempted=BULK_TIMESTAMP,
                    ringing=None, connected=None, ended=BULK_TIMESTAMP,
                    outcome="CONNECTED_ENDED", service="svc-stable", snapshot="Bulk Call",
                )
        writer.insert("call_history", CALL_COLUMNS, bulk_calls())

    if writer.info("call_history_deletions"):
        writer.insert("call_history_deletions", CALL_DELETION_COLUMNS, [
            {"callAttemptId": CALL_FINALIZED_COMMON, "localIdentityHash": LOCAL_IDENTITY,
             "deletedAt": BASE_TIMESTAMP + 40},
            {"callAttemptId": CALL_FINALIZED_RARE, "localIdentityHash": SECOND_IDENTITY,
             "deletedAt": BASE_TIMESTAMP + 50},
        ])
        writer.insert("call_history_deletions", CALL_DELETION_COLUMNS,
                      ({"callAttemptId": bulk_call_attempt_id(i), "localIdentityHash": LOCAL_IDENTITY,
                        "deletedAt": BULK_TIMESTAMP} for i in range(MATCHING_ROWS, size)))

    if writer.info("preferred_propagation_nodes"):
        writer.insert("preferred_propagation_nodes", PREFERRED_COLUMNS, [
            {"destinationHash": destination_hash(2), "priority": 1, "networkRestriction": "none",
             "enabled": 1, "displayName": "Relay Two", "publicKey": "relay-two-key",
             "lastFailureCode": None, "lastFailureExplanation": None, "lastFailureAt": None},
            {"destinationHash": destination_hash(8), "priority": 2, "networkRestriction": "tcp",
             "enabled": 1, "displayName": "Rare Relay", "publicKey": "rare-relay-key",
             "lastFailureCode": 5, "lastFailureExplanation": "timeout", "lastFailureAt": BASE_TIMESTAMP - 100},
        ])
        def preferred_bulk() -> Iterator[dict[str, Any]]:
            for i in range(MATCHING_ROWS, size):
                if i % 3 == 2:
                    yield {"destinationHash": destination_hash(i), "priority": 10 + (i % 50),
                           "networkRestriction": "none", "enabled": 1 if i % 2 == 0 else 0,
                           "displayName": f"Relay {i}", "publicKey": f"relay-key-{i}",
                           "lastFailureCode": None, "lastFailureExplanation": None, "lastFailureAt": None}
        writer.insert("preferred_propagation_nodes", PREFERRED_COLUMNS, preferred_bulk())

    if writer.info("interface_first_seen"):
        writer.insert("interface_first_seen", INTERFACE_COLUMNS, [
            {"interfaceId": "tcp", "firstSeenTimestamp": BASE_TIMESTAMP},
            {"interfaceId": "ble", "firstSeenTimestamp": BASE_TIMESTAMP + 1},
        ])

    if writer.info("rmsp_servers"):
        writer.insert("rmsp_servers", RMSP_COLUMNS, [
            {"destinationHash": destination_hash(i), "serverName": f"Relay Server {i}",
             "publicKey": _public_key(i + 1, 0x55), "coverageGeohashes": "u4gu,dr5r",
             "minZoom": 5, "maxZoom": 12, "formats": '["png"]', "layers": "map,roads",
             "dataUpdatedTimestamp": BASE_TIMESTAMP + i, "dataSize": 2048 * (i + 1),
             "version": "1.0", "lastSeenTimestamp": BASE_TIMESTAMP + i, "hops": 1 + i % 3}
            for i in (0, 1, 2, 9)
        ])

    if writer.info("offline_map_regions"):
        writer.insert("offline_map_regions", OFFLINE_COLUMNS, [
            {"id": OFFLINE_ID_READ, "name": "Hudson Valley", "centerLatitude": 40.70,
             "centerLongitude": -73.90, "radiusKm": 80, "minZoom": 6, "maxZoom": 14,
             "status": "COMPLETE", "mbtilesPath": "/tmp/hudson.mbtiles", "tileCount": 800,
             "sizeBytes": 100_000, "downloadProgress": 1.0, "errorMessage": None,
             "createdAt": BASE_TIMESTAMP - 1000, "completedAt": BASE_TIMESTAMP - 500,
             "source": "remote", "tileVersion": "v1", "maplibreRegionId": OFFLINE_MAPLIBRE_ID,
             "localStylePath": "/tmp/hudson-style.json", "isDefault": 0},
            {"id": OFFLINE_ID_DEFAULT, "name": "Capital District", "centerLatitude": 42.65,
             "centerLongitude": -73.75, "radiusKm": 70, "minZoom": 6, "maxZoom": 14,
             "status": "COMPLETE", "mbtilesPath": "/tmp/capital.mbtiles", "tileCount": 600,
             "sizeBytes": 80_000, "downloadProgress": 1.0, "errorMessage": None,
             "createdAt": BASE_TIMESTAMP - 900, "completedAt": BASE_TIMESTAMP - 400,
             "source": "remote", "tileVersion": "v1", "maplibreRegionId": None,
             "localStylePath": None, "isDefault": 1},
            {"id": OFFLINE_ID_WRITE, "name": "Pending Region", "centerLatitude": 40.75,
             "centerLongitude": -73.95, "radiusKm": 60, "minZoom": 6, "maxZoom": 14,
             "status": "DOWNLOADING", "mbtilesPath": None, "tileCount": 0,
             "sizeBytes": 0, "downloadProgress": 0.25, "errorMessage": None,
             "createdAt": BASE_TIMESTAMP - 800, "completedAt": None, "source": "remote",
             "tileVersion": None, "maplibreRegionId": None, "localStylePath": None,
             "isDefault": 0},
            {"id": OFFLINE_ID_ERROR, "name": "Errored Region", "centerLatitude": 41.0,
             "centerLongitude": -74.0, "radiusKm": 40, "minZoom": 7, "maxZoom": 13,
             "status": "ERROR", "mbtilesPath": None, "tileCount": 0, "sizeBytes": 0,
             "downloadProgress": 0.1, "errorMessage": "network timeout",
             "createdAt": BASE_TIMESTAMP - 700, "completedAt": None, "source": "remote",
             "tileVersion": None, "maplibreRegionId": None, "localStylePath": None,
             "isDefault": 0},
        ])

    if writer.info("custom_themes"):
        writer.insert("custom_themes", THEME_COLUMNS, [
            {"id": THEME_ID_COMMON, "name": THEME_COMMON_NAME, "description": "Ocean theme",
             "createdTimestamp": BASE_TIMESTAMP - 1000, "modifiedTimestamp": BASE_TIMESTAMP - 900,
             "baseTheme": None, "seedPrimary": 0x1F4E79, "seedSecondary": 0x2B6CB0,
             "seedTertiary": 0x805AD5, "lightPrimary": 0x1F4E79, "lightOnPrimary": 0xFFFFFF,
             "lightPrimaryContainer": 0xD9EAF7, "lightOnPrimaryContainer": 0x0A2540,
             "lightSecondary": 0x2B6CB0, "lightOnSecondary": 0xFFFFFF,
             "lightSecondaryContainer": 0xD6E4F5, "lightOnSecondaryContainer": 0x0B2E55,
             "lightTertiary": 0x805AD5, "lightOnTertiary": 0xFFFFFF,
             "lightTertiaryContainer": 0xE9DDF5, "lightOnTertiaryContainer": 0x2F1A4D,
             "darkPrimary": 0x91C9FF, "darkOnPrimary": 0x002B4D,
             "darkPrimaryContainer": 0x00497A, "darkOnPrimaryContainer": 0xD9EAF7,
             "darkSecondary": 0x99C8F2, "darkOnSecondary": 0x00315A,
             "darkSecondaryContainer": 0x004A79, "darkOnSecondaryContainer": 0xD6E4F5,
             "darkTertiary": 0xC6A8F2, "darkOnTertiary": 0x2F1A4D,
             "darkTertiaryContainer": 0x4A2F73, "darkOnTertiaryContainer": 0xE9DDF5,
             "extendedColorsJson": None, "isBuiltIn": 0},
            {"id": THEME_ID_SECOND, "name": THEME_SECOND_NAME, "description": "Forest theme",
             "createdTimestamp": BASE_TIMESTAMP - 800, "modifiedTimestamp": BASE_TIMESTAMP - 700,
             "baseTheme": "dynamic", "seedPrimary": 0x2F6F4E, "seedSecondary": 0x4E8D6B,
             "seedTertiary": 0xA3C48C, "lightPrimary": 0x2F6F4E, "lightOnPrimary": 0xFFFFFF,
             "lightPrimaryContainer": 0xD5E8DC, "lightOnPrimaryContainer": 0x0A2818,
             "lightSecondary": 0x4E8D6B, "lightOnSecondary": 0xFFFFFF,
             "lightSecondaryContainer": 0xDCEFE4, "lightOnSecondaryContainer": 0x0A2818,
             "lightTertiary": 0xA3C48C, "lightOnTertiary": 0xFFFFFF,
             "lightTertiaryContainer": 0xE6F2E1, "lightOnTertiaryContainer": 0x1E3A24,
             "darkPrimary": 0x91D7B3, "darkOnPrimary": 0x002111,
             "darkPrimaryContainer": 0x143D25, "darkOnPrimaryContainer": 0xD5E8DC,
             "darkSecondary": 0x9BD4B9, "darkOnSecondary": 0x002111,
             "darkSecondaryContainer": 0x1A482C, "darkOnSecondaryContainer": 0xDCEFE4,
             "darkTertiary": 0xC5DFB2, "darkOnTertiary": 0x1E3A24,
             "darkTertiaryContainer": 0x36573A, "darkOnTertiaryContainer": 0xE6F2E1,
             "extendedColorsJson": None, "isBuiltIn": 1},
        ])

    if analyze:
        connection.execute("ANALYZE")
    return dict(writer.counts)
