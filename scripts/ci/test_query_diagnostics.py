"""Unit tests for the host SQLite query diagnostics (stdlib unittest).

Run: python3 -m unittest discover -s scripts/ci -p 'test_*.py'
Wired into CI through the `budgetTests` finalizer of `cpdCheck`.

These tests pin the report-only prototypes independently of the repository's
current DAO/schema state: the map diagnostic's correctness and scaling
comparison, and the Room query review's changed/added/removed/renamed queries,
schema replay, parser/generated-query gaps, and visible tool failures.
"""

import contextlib
import hashlib
import io
import json
import sqlite3
import subprocess
import sys
import tempfile
import unittest
from datetime import date
from pathlib import Path

DIAGNOSTICS = Path(__file__).resolve().parent.parent / "diagnostics"
sys.path.insert(0, str(DIAGNOSTICS))

import kotlin_queries as kotlin
import map_query_scaling as map_scaling
import query_budgets as query_budgets
import query_fixtures as query_fixtures
import query_profiles as query_profiles
import room_query_review as room_review
import sqlite_support as sqlite_support

ANNOUNCES_CREATE = (
    "CREATE TABLE IF NOT EXISTS `${TABLE_NAME}` ("
    "`destinationHash` TEXT NOT NULL, `peerName` TEXT NOT NULL, "
    "`publicKey` BLOB NOT NULL, `appData` BLOB, `hops` INTEGER NOT NULL, "
    "`lastSeenTimestamp` INTEGER NOT NULL, `nodeType` TEXT NOT NULL, "
    "`receivingInterface` TEXT, `receivingInterfaceType` TEXT, `aspect` TEXT, "
    "`isFavorite` INTEGER NOT NULL, `favoritedTimestamp` INTEGER, "
    "`stampCost` INTEGER, `stampCostFlexibility` INTEGER, `peeringCost` INTEGER, "
    "`propagationTransferLimitKb` INTEGER, `computedIdentityHash` TEXT, "
    "PRIMARY KEY(`destinationHash`))"
)
LAST_SEEN_INDEX = (
    "CREATE INDEX IF NOT EXISTS `index_announces_lastSeenTimestamp` "
    "ON `${TABLE_NAME}` (`lastSeenTimestamp`)"
)
PEER_ICONS_CREATE = (
    "CREATE TABLE IF NOT EXISTS `${TABLE_NAME}` ("
    "`destinationHash` TEXT NOT NULL, `iconName` TEXT NOT NULL, "
    "`foregroundColor` TEXT NOT NULL, `backgroundColor` TEXT NOT NULL, "
    "`updatedTimestamp` INTEGER NOT NULL, PRIMARY KEY(`destinationHash`))"
)
RECEIVED_LOCATIONS_CREATE = (
    "CREATE TABLE IF NOT EXISTS `${TABLE_NAME}` ("
    "`id` TEXT NOT NULL, `senderHash` TEXT NOT NULL, `latitude` REAL NOT NULL, "
    "`longitude` REAL NOT NULL, `accuracy` REAL NOT NULL, `timestamp` INTEGER NOT NULL, "
    "`expiresAt` INTEGER, `receivedAt` INTEGER NOT NULL, "
    "`approximateRadius` INTEGER NOT NULL, `appearanceJson` TEXT, PRIMARY KEY(`id`))"
)
RECEIVED_LOCATIONS_INDEX = (
    "CREATE INDEX IF NOT EXISTS `index_received_locations_senderHash` "
    "ON `${TABLE_NAME}` (`senderHash`)"
)
SIGHTINGS_CREATE = (
    "CREATE TABLE IF NOT EXISTS `${TABLE_NAME}` ("
    "`destinationHash` TEXT NOT NULL, `interfaceType` TEXT NOT NULL, "
    "`receivingInterface` TEXT, `lastSeenTimestamp` INTEGER NOT NULL, "
    "`hops` INTEGER NOT NULL)"
)
PEER_IDENTITIES_CREATE = (
    "CREATE TABLE IF NOT EXISTS `${TABLE_NAME}` ("
    "`peerHash` TEXT NOT NULL, `publicKey` BLOB NOT NULL, "
    "`lastSeenTimestamp` INTEGER NOT NULL)"
)
CONTACTS_CREATE = (
    "CREATE TABLE IF NOT EXISTS `${TABLE_NAME}` ("
    "`destinationHash` TEXT NOT NULL, `identityHash` TEXT NOT NULL, "
    "`publicKey` BLOB NOT NULL, `customNickname` TEXT, `notes` TEXT, `tags` TEXT, "
    "`addedTimestamp` INTEGER NOT NULL, `addedVia` TEXT NOT NULL, "
    "`lastInteractionTimestamp` INTEGER, `isPinned` INTEGER NOT NULL, "
    "`status` TEXT NOT NULL, `isMyRelay` INTEGER NOT NULL, "
    "PRIMARY KEY(`destinationHash`, `identityHash`))"
)
LOCAL_IDENTITIES_CREATE = (
    "CREATE TABLE IF NOT EXISTS `${TABLE_NAME}` ("
    "`identityHash` TEXT NOT NULL, `destinationHash` TEXT NOT NULL, "
    "`isActive` INTEGER NOT NULL, PRIMARY KEY(`identityHash`))"
)
CONVERSATIONS_CREATE = (
    "CREATE TABLE IF NOT EXISTS `${TABLE_NAME}` ("
    "`peerHash` TEXT NOT NULL, `identityHash` TEXT NOT NULL, "
    "`peerName` TEXT NOT NULL, PRIMARY KEY(`peerHash`, `identityHash`))"
)


def add_nullable_column(create_sql: str) -> str:
    marker = "PRIMARY KEY(`"
    if marker not in create_sql:
        raise ValueError("schema fixture has no PRIMARY KEY marker")
    return create_sql.replace(marker, "`extraNullable` TEXT, " + marker, 1)


def schema_document(version: int, *, last_seen_index: bool) -> dict:
    indices = []
    if last_seen_index:
        indices.append(
            {
                "name": "index_announces_lastSeenTimestamp",
                "unique": False,
                "createSql": LAST_SEEN_INDEX,
            }
        )
    return {
        "database": {
            "version": version,
            "entities": [
                {"tableName": "announces", "createSql": ANNOUNCES_CREATE, "indices": indices}
            ],
            "setupQueries": [],
        }
    }


def database_source(version: int) -> str:
    return (
        "package network.columba.app.data.db\n"
        "@Database(entities = [AnnounceEntity::class], version = "
        f"{version}, exportSchema = true)\n"
        "abstract class ColumbaDatabase : RoomDatabase()\n"
    )


SAMPLE_DAO_PATH = "data/src/main/java/network/columba/app/data/db/dao/SampleDao.kt"


def announce_schema_info(*, version: int = 1, last_seen_index: bool = True) -> room_review.SchemaInfo:
    database = schema_document(version, last_seen_index=last_seen_index)["database"]
    return room_review.SchemaInfo(
        version=version,
        database=database,
        fingerprint=room_review.schema_fingerprint(database),
        database_source_fingerprint="test",
        source_changed_note=None,
    )


def parse_query(source: str, method: str, dao_path: str = SAMPLE_DAO_PATH) -> kotlin.QueryDeclaration:
    queries, _ = kotlin.scan_declarations(source, dao_path)
    return next(query for query in queries if query.method == method)


def active_identity_schema_info(*, version: int = 1) -> room_review.SchemaInfo:
    database = {
        "version": version,
        "entities": [
            {"tableName": "contacts", "createSql": CONTACTS_CREATE, "indices": []},
            {"tableName": "local_identities", "createSql": LOCAL_IDENTITIES_CREATE, "indices": []},
            {"tableName": "conversations", "createSql": CONVERSATIONS_CREATE, "indices": []},
        ],
        "setupQueries": [],
    }
    return room_review.SchemaInfo(
        version=version,
        database=database,
        fingerprint=room_review.schema_fingerprint(database),
        database_source_fingerprint="test",
        source_changed_note=None,
    )

def manifest_for_test(*, exceptions: list[dict] | None = None, engine: str | None = None,
                      fixture_version: str | None = None) -> dict:
    document = json.loads(query_budgets.DEFAULT_MANIFEST_PATH.read_text(encoding="utf-8"))
    document["engine"] = engine or query_budgets.current_engine()
    document["fixture_version"] = fixture_version or query_fixtures.FIXTURE_VERSION
    document["exceptions"] = list(exceptions or [])
    return query_budgets.validate_manifest(document)


def fake_metric(*, callbacks: int = 0, rows: int = 0, plan: list[str] | None = None,
                capped: bool = False, expectation_ok: bool | None = True,
                affected_rows: int | None = None, committed_effect: bool | None = None,
                wal_growth_bytes: int | None = None) -> dict:
    return {
        "executed": True,
        "reason": None,
        "callbacks": callbacks,
        "rows": rows,
        "bytes_materialized": 0,
        "capped": capped,
        "plan": plan if plan is not None else ["SCAN test"],
        "sort_work": False,
        "full_scan_steps": 1,
        "expectation": "test",
        "expectation_ok": expectation_ok,
        "affected_rows": affected_rows,
        "committed_effect": committed_effect,
        "transactions": 1,
        "committed": True,
        "wal_growth_bytes": wal_growth_bytes,
    }


PROFILE_DAO_SOURCE = """\
@Dao
interface SampleDao {
    @Query("SELECT destinationHash FROM announces WHERE destinationHash = :destinationHash LIMIT 1")
    suspend fun pointLookup(destinationHash: String): String?

    @Query("SELECT EXISTS(SELECT 1 FROM announces WHERE destinationHash = :destinationHash)")
    suspend fun hasAnnounce(destinationHash: String): Int

    @Query("SELECT COUNT(*) FROM announces WHERE lastSeenTimestamp > :sinceTimestamp")
    suspend fun incrementalCount(sinceTimestamp: Long): Int

    @Query("SELECT destinationHash FROM announces WHERE peerName LIKE '%' || :query || '%'")
    suspend fun exportPeers(query: String): List<String>

    @Query("SELECT destinationHash FROM announces ORDER BY destinationHash")
    suspend fun exportAllRows(): List<String>

    @Query("SELECT destinationHash FROM announces WHERE lastSeenTimestamp > :cursorTimestamp ORDER BY lastSeenTimestamp LIMIT :limit")
    suspend fun pageAnnounces(cursorTimestamp: Long, limit: Int): List<String>

    @Query("SELECT destinationHash FROM announces ORDER BY lastSeenTimestamp DESC LIMIT :limit OFFSET :offset")
    suspend fun announceBatch(limit: Int, offset: Int): List<String>

    @Query("SELECT destinationHash FROM announces WHERE (:isFavorite IS NULL OR isFavorite = :isFavorite) AND nodeType IN (:nodeTypes) ORDER BY destinationHash LIMIT :limit")
    suspend fun filterPage(isFavorite: Int?, nodeTypes: List<String>, limit: Int): List<String>

    @Query("SELECT destinationHash FROM announces WHERE peerName IN (SELECT peerName FROM announces WHERE peerName = :query)")
    suspend fun slowLookup(query: String): List<String>

    @Query("DELETE FROM announces WHERE destinationHash = :destinationHash")
    suspend fun deleteAnnounce(destinationHash: String)
}
"""


ACTIVE_IDENTITY_CONTACT_DAO_PATH = (
    "data/src/main/java/network/columba/app/data/db/dao/ContactDao.kt"
)
ACTIVE_IDENTITY_CONVERSATION_DAO_PATH = (
    "data/src/main/java/network/columba/app/data/db/dao/ConversationDao.kt"
)
ACTIVE_IDENTITY_CONTACT_DAO_SOURCE = '''
@Dao
interface ContactDao {
    /**
     * Announce-path contact read scoped to the active identity inside the statement.
     */
    @Query(
        """
        SELECT * FROM contacts
        WHERE destinationHash = :destinationHash
          AND identityHash = (SELECT identityHash FROM local_identities WHERE isActive = 1 LIMIT 1)
        """,
    )
    suspend fun getContactForActiveIdentity(destinationHash: String): ContactEntity?
}
'''
ACTIVE_IDENTITY_CONVERSATION_DAO_SOURCE = '''
@Dao
interface ConversationDao {
    /**
     * Announce-path rename scoped to the active identity inside the statement.
     */
    @Query(
        """
        UPDATE conversations SET peerName = :peerName
        WHERE peerHash = :peerHash
          AND identityHash = (SELECT identityHash FROM local_identities WHERE isActive = 1 LIMIT 1)
        """,
    )
    suspend fun updatePeerNameForActiveIdentity(
        peerHash: String,
        peerName: String,
    )
}
'''

class KotlinQueryParserTest(unittest.TestCase):
    def test_literal_queries_and_unsupported_declarations_are_classified(self):
        source = """\
@Dao
interface SampleDao {
    // @Query("SELECT ignored FROM comments")
    @Query("SELECT * FROM a WHERE id = :id")
    suspend fun find(id: Long?): A?

    @Query(
        \"\"\"
        SELECT * FROM b
        WHERE x = :x
        \"\"\",
    )
    fun find(x: Int): B?

    @Query("SELECT " + "1")
    fun broken(): Int

    @RawQuery
    suspend fun raw(query: SupportSQLiteQuery): List<C>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: E)
}
"""
        queries, gaps = kotlin.scan_declarations(source, "dao/SampleDao.kt")

        self.assertEqual(
            [(query.method, query.signature) for query in queries],
            [("find", "fun find(Long)"), ("find", "fun find(Int)")],
        )
        self.assertIn("SELECT * FROM a WHERE id = :id", queries[0].sql)
        self.assertIn("SELECT * FROM b WHERE x = :x", queries[1].fingerprint)
        self.assertNotIn("ignored", queries[0].sql)

        gap_kinds = [gap.kind for gap in gaps]
        self.assertEqual(
            sorted(gap_kinds), ["generated_operation", "parse_failure", "raw_query"]
        )
        by_kind = {gap.kind: gap for gap in gaps}
        self.assertIn("unexpected tokens", by_kind["parse_failure"].reason)
        self.assertIn("@RawQuery", by_kind["raw_query"].reason)
        self.assertIn("@Insert", by_kind["generated_operation"].reason)

    def test_sql_fingerprint_preserves_quoted_whitespace(self):
        self.assertNotEqual(
            kotlin.query_fingerprint("SELECT 'a b' AS value"),
            kotlin.query_fingerprint("SELECT 'a  b' AS value"),
        )
        self.assertEqual(
            kotlin.query_fingerprint("SELECT   1\nFROM   table"),
            kotlin.query_fingerprint("SELECT 1 FROM table"),
        )

    def test_named_query_argument_and_trailing_comma_are_accepted(self):
        source = """\
@Dao
interface SampleDao {
    @Query(value = "SELECT 1",)
    fun one(): Int
}
"""
        queries, gaps = kotlin.scan_declarations(source, "dao/SampleDao.kt")
        self.assertEqual([query.signature for query in queries], ["fun one()"])
        self.assertEqual(gaps, [])


class SqliteSupportTest(unittest.TestCase):
    def test_latest_schema_rejects_version_mismatch_and_missing_schema(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            schema_dir = root / "schema"
            schema_dir.mkdir()
            (schema_dir / "2.json").write_text(
                json.dumps({"database": {"version": 1, "entities": []}}),
                encoding="utf-8",
            )
            with self.assertRaises(sqlite_support.DiagnosticError) as ctx:
                sqlite_support.find_latest_schema(schema_dir)
            self.assertIn("advertises version 1", str(ctx.exception))

            (schema_dir / "2.json").unlink()
            with self.assertRaises(sqlite_support.DiagnosticError) as ctx:
                sqlite_support.find_latest_schema(schema_dir)
            self.assertIn("no exported Room schema JSON", str(ctx.exception))

    def test_progress_handler_caps_long_running_sql(self):
        database = schema_document(1, last_seen_index=True)["database"]
        connection = sqlite_support.build_database(database)
        try:
            probe = sqlite_support.execute_with_work(
                connection,
                "WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n WHERE x < 1000) "
                "SELECT x FROM n",
                {},
                interval=1,
                cap=3,
            )
            self.assertTrue(probe.capped)
            self.assertIsNone(probe.rows)
            self.assertEqual(probe.callbacks, 3)
        finally:
            connection.close()

    def test_query_plan_returns_diagnostic_lines(self):
        database = schema_document(1, last_seen_index=True)["database"]
        connection = sqlite_support.build_database(database)
        try:
            plan = sqlite_support.query_plan(
                connection,
                "SELECT destinationHash FROM announces WHERE lastSeenTimestamp > :sinceTimestamp",
                {"sinceTimestamp": 1},
            )
            self.assertTrue(plan)
            self.assertTrue(any("index_announces_lastSeenTimestamp" in step for step in plan))
        finally:
            connection.close()


class MapQueryScalingDiagnosticTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.root = Path(self._tmp.name)
        dao = self.root / map_scaling.DAO_PATH
        dao.parent.mkdir(parents=True)
        dao.write_text(
            """\
package network.columba.app.data.db.dao

@Dao
interface AnnounceDao {
    @Query(
        \"\"\"
        SELECT a.destinationHash, a.peerName, pi.iconName
        FROM announces a
        LEFT JOIN peer_icons pi ON a.destinationHash = pi.destinationHash
        WHERE lower(a.destinationHash) IN (SELECT DISTINCT lower(senderHash) FROM received_locations)
        \"\"\",
    )
    fun getAnnouncesForLocationSenders(): Flow<List<MapAnnounceLookup>>
}
""",
            encoding="utf-8",
        )
        schema_dir = self.root / map_scaling.SCHEMA_DIR
        schema_dir.mkdir(parents=True)
        document = {
            "database": {
                "version": 1,
                "entities": [
                    {
                        "tableName": "announces",
                        "createSql": ANNOUNCES_CREATE,
                        "indices": [],
                    },
                    {
                        "tableName": "peer_icons",
                        "createSql": PEER_ICONS_CREATE,
                        "indices": [],
                    },
                    {
                        "tableName": "received_locations",
                        "createSql": RECEIVED_LOCATIONS_CREATE,
                        "indices": [
                            {
                                "name": "index_received_locations_senderHash",
                                "unique": False,
                                "createSql": RECEIVED_LOCATIONS_INDEX,
                            }
                        ],
                    },
                ],
                "setupQueries": [],
            }
        }
        (schema_dir / "1.json").write_text(json.dumps(document), encoding="utf-8")

    def tearDown(self):
        self._tmp.cleanup()

    def test_reports_full_results_and_unrelated_row_growth(self):
        result = map_scaling.diagnose(self.root, sizes=(100, 1000), senders=5)

        self.assertEqual(result["method"], "getAnnouncesForLocationSenders")
        self.assertEqual(result["senders"], 5)
        self.assertTrue(result["lowered_destination"])
        zero_checks = result["zero_sender_checks"]
        self.assertEqual([check["size"] for check in zero_checks], [100, 1000])
        for check in zero_checks:
            self.assertEqual(check["current_rows"], 0)
            self.assertEqual(check["bare_rows"], 0)
        self.assertGreater(zero_checks[1]["current_work"], zero_checks[0]["current_work"])

        rows = result["sizes"]
        self.assertEqual([row["size"] for row in rows], [100, 1000])
        for row in rows:
            self.assertEqual(row["current_rows"], 5)
            self.assertEqual(row["bare_rows"], 5)
            self.assertNotEqual(row["current_plan"], row["bare_plan"])
        self.assertGreater(rows[1]["current_work"], rows[0]["current_work"])
        self.assertLess(rows[1]["bare_work"], rows[1]["current_work"])

        output = map_scaling.format_report(result)
        self.assertIn("Map query scaling diagnostic (report-only)", output)
        self.assertIn("Report-only: excessive scaling is printed but does not fail yet.", output)

    def test_missing_query_fails_visibly_with_recorded_gaps(self):
        dao = self.root / map_scaling.DAO_PATH
        dao.write_text(
            """\
@Dao
interface AnnounceDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: AnnounceEntity)
}
""",
            encoding="utf-8",
        )
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = map_scaling.main(["--root", str(self.root), "--sizes", "100", "--senders", "1"])
        self.assertEqual(code, 2)
        self.assertEqual(out.getvalue(), "")
        self.assertIn("getAnnouncesForLocationSenders", err.getvalue())
        self.assertIn("generated_operation", err.getvalue())

    def test_fixture_inserts_survive_extra_nullable_columns(self):
        schema_path = self.root / map_scaling.SCHEMA_DIR / "1.json"
        document = json.loads(schema_path.read_text(encoding="utf-8"))
        for entity in document["database"]["entities"]:
            entity["createSql"] = add_nullable_column(entity["createSql"])
        schema_path.write_text(json.dumps(document), encoding="utf-8")

        result = map_scaling.diagnose(self.root, sizes=(100, 1000), senders=5)
        for row in result["sizes"]:
            self.assertEqual(row["current_rows"], 5)
            self.assertEqual(row["bare_rows"], 5)

    def test_bare_rewrite_only_touches_destination_column(self):
        sql = (
            "SELECT a.destinationHash FROM announces a "
            "WHERE lower(a.destinationHash) IN (SELECT DISTINCT lower(senderHash) FROM received_locations)"
        )
        rewritten, lowered = map_scaling.bare_destination_sql(sql)
        self.assertTrue(lowered)
        self.assertIn("WHERE a.destinationHash IN", rewritten)
        self.assertIn("lower(senderHash)", rewritten)
        unchanged, lowered_again = map_scaling.bare_destination_sql(
            "SELECT destinationHash FROM announces WHERE destinationHash = :hash"
        )
        self.assertEqual(unchanged, "SELECT destinationHash FROM announces WHERE destinationHash = :hash")
        self.assertFalse(lowered_again)


BASE_DAO = """\
package network.columba.app.data.db.dao

@Dao
interface SampleDao {
    @Query("SELECT destinationHash FROM announces WHERE destinationHash = :destinationHash LIMIT 1")
    suspend fun pointLookup(destinationHash: String): String?

    @Query("SELECT destinationHash FROM announces WHERE lastSeenTimestamp > :sinceTimestamp")
    suspend fun incrementalCount(sinceTimestamp: Long): List<String>

    @Query("SELECT destinationHash FROM announces WHERE lastSeenTimestamp > :sinceTimestamp")
    suspend fun timeWindow(sinceTimestamp: Long): List<String>

    @Query("SELECT destinationHash FROM announces WHERE lastSeenTimestamp > :sinceTimestamp")
    suspend fun renamedTimeWindow(sinceTimestamp: Long): List<String>

    @Query("SELECT destinationHash FROM announces ORDER BY destinationHash LIMIT :limit")
    fun exportRows(limit: Int): Flow<List<String>>

    @Query("SELECT " + "destinationHash FROM announces LIMIT 1")
    fun parserFailureProbe(): String?

    @RawQuery
    suspend fun existingRawQuery(query: SupportSQLiteQuery): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRow(row: AnnounceEntity)

    @Query("SELECT 1")
    fun removedProbe(): Int
}
"""

HEAD_DAO = """\
package network.columba.app.data.db.dao

@Dao
interface SampleDao {
    @Query("SELECT destinationHash FROM announces WHERE destinationHash = :destinationHash LIMIT 1")
    suspend fun pointLookup(destinationHash: String): String?

    @Query("SELECT destinationHash FROM announces WHERE COALESCE(lastSeenTimestamp, 0) > :sinceTimestamp")
    suspend fun incrementalCount(sinceTimestamp: Long): List<String>

    @Query("SELECT destinationHash FROM announces WHERE lastSeenTimestamp > :sinceTimestamp")
    suspend fun timeWindow(sinceTimestamp: Long): List<String>

    @Query("SELECT destinationHash FROM announces WHERE lastSeenTimestamp > :sinceTimestamp")
    suspend fun renamedTimeWindowAfter(sinceTimestamp: Long): List<String>

    @Query("SELECT destinationHash FROM announces ORDER BY destinationHash LIMIT :limit")
    fun exportRowsAfterRename(limit: Int): Flow<List<String>>

    @Query("SELECT " + "destinationHash FROM announces LIMIT 1")
    fun parserFailureProbe(): String?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRow(row: AnnounceEntity)

    @Query("SELECT destinationHash FROM announces WHERE peerName = :query LIMIT 1")
    suspend fun findByPeerName(query: String): String?

    @Query("SELECT destinationHash FROM announces")
    fun exportAllRows(): Flow<List<String>>

    @RawQuery
    suspend fun newRawQuery(query: SupportSQLiteQuery): List<String>

    @Query("SELECT peerName " + "FROM announces LIMIT 1")
    fun newParserFailure(): String?
}
"""

CALLER_SOURCE = """\
package network.columba.app.query

class QueryCaller {
    suspend fun use(dao: SampleDao) {
        dao.incrementalCount(1L)
    }
}
"""


class RoomQueryReviewTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.root = Path(self._tmp.name)
        self._git("init", "-b", "main")
        self._write_base()
        self._commit("base", tag="base")
        self._write_head()
        self._commit("head", tag="head")

    def tearDown(self):
        self._tmp.cleanup()

    def _git(self, *args: str) -> None:
        completed = subprocess.run(
            ["git", "-C", str(self.root), *args],
            capture_output=True,
            text=True,
            check=False,
        )
        if completed.returncode != 0:
            self.fail(f"git {' '.join(args)} failed: {completed.stderr or completed.stdout}")

    def _commit(self, message: str, *, tag: str) -> None:
        self._git("add", "-A")
        self._git("-c", "user.name=Diagnostics Test", "-c", "user.email=diagnostics@example.invalid", "commit", "-m", message)
        self._git("tag", tag)

    def _write_schema(self, version: int, *, last_seen_index: bool) -> None:
        schema_dir = self.root / room_review.SCHEMA_PREFIX
        schema_dir.mkdir(parents=True, exist_ok=True)
        (schema_dir / f"{version}.json").write_text(
            json.dumps(schema_document(version, last_seen_index=last_seen_index)),
            encoding="utf-8",
        )

    def _write_database_source(self, version: int) -> None:
        path = self.root / room_review.DATABASE_SOURCE
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(database_source(version), encoding="utf-8")

    def _write_dao(self, source: str) -> None:
        path = self.root / "data/src/main/java/network/columba/app/data/db/dao/SampleDao.kt"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(source, encoding="utf-8")

    def _write_base(self) -> None:
        self._write_schema(1, last_seen_index=True)
        self._write_database_source(1)
        self._write_dao(BASE_DAO)

    def _write_head(self) -> None:
        self._write_schema(2, last_seen_index=False)
        self._write_database_source(2)
        self._write_dao(HEAD_DAO)
        caller = self.root / "app/src/main/java/network/columba/app/query/QueryCaller.kt"
        caller.parent.mkdir(parents=True, exist_ok=True)
        caller.write_text(CALLER_SOURCE, encoding="utf-8")

    def test_acceptance_scenarios_are_reported_without_failing(self):
        result = room_review.review(self.root, "base", "head")

        summary = result["summary"]
        self.assertTrue(summary["schema_changed"])
        self.assertGreater(summary["schema_replayed_queries"], 0)
        self.assertIn(
            "index removed: announces.index_announces_lastSeenTimestamp",
            result["schemas"]["changes"],
        )
        self.assertIn("schema version 1 -> 2", result["schemas"]["changes"])

        findings = result["findings"]
        by_kind = {}
        for finding in findings:
            by_kind.setdefault(finding["kind"], []).append(finding)

        changed = by_kind["changed"]
        self.assertEqual(len(changed), 1)
        incremental = changed[0]
        self.assertEqual(incremental["method"], "incrementalCount")
        self.assertTrue(incremental["high_work"])
        self.assertTrue(incremental["plan_changed"])
        self.assertEqual(incremental["base"]["probes"]["40000"]["rows"], 10)
        self.assertEqual(incremental["head"]["probes"]["40000"]["rows"], 10)
        self.assertTrue(
            any(path.startswith("app/src/main/java/") for path in incremental["callers"])
        )
        self.assertEqual(
            incremental["reproduce"],
            "python3 scripts/diagnostics/room_query_review.py base head",
        )

        replay = by_kind["schema_replay"]
        self.assertEqual(
            sorted(finding["method"] for finding in replay),
            ["renamedTimeWindowAfter", "timeWindow"],
        )
        self.assertTrue(all(finding["plan_changed"] for finding in replay))
        self.assertTrue(all(finding["high_work"] for finding in replay))
        renamed_replay = next(
            finding for finding in replay if finding["method"] == "renamedTimeWindowAfter"
        )
        self.assertEqual(renamed_replay["base"]["record"]["method"], "renamedTimeWindow")
        self.assertIn("renamed query replayed", renamed_replay["notes"][0])

        added = by_kind["added"]
        self.assertEqual(
            sorted(finding["method"] for finding in added), ["exportAllRows", "findByPeerName"]
        )
        peer_lookup = next(finding for finding in added if finding["method"] == "findByPeerName")
        self.assertTrue(peer_lookup["high_work"])
        export = next(finding for finding in added if finding["method"] == "exportAllRows")
        self.assertEqual(export["head"]["probes"]["40000"]["rows"], 40000)
        self.assertEqual(export["head"]["probes"]["1000"]["rows"], 1000)

        self.assertEqual([record["method"] for record in result["removed"]], ["removedProbe"])
        self.assertEqual(
            {
                (record["base"]["method"], record["head"]["method"])
                for record in result["renamed"]
            },
            {
                ("exportRows", "exportRowsAfterRename"),
                ("renamedTimeWindow", "renamedTimeWindowAfter"),
            },
        )
        self.assertNotIn(
            "renamedTimeWindowAfter", [finding["method"] for finding in added]
        )

        new_gaps = result["gaps"]["new"]
        new_gap_kinds = {gap["kind"] for gap in new_gaps}
        self.assertEqual(new_gap_kinds, {"raw_query", "parse_failure"})
        raw_gap = next(gap for gap in new_gaps if gap["kind"] == "raw_query")
        self.assertEqual(raw_gap["method"], "newRawQuery")
        self.assertIn("@RawQuery", raw_gap["reason"])
        self.assertTrue(all(gap["reason"] for gap in new_gaps))
        self.assertEqual(summary["new_gaps"], 2)
        self.assertIn("raw_query", {gap["kind"] for gap in result["gaps"]["disappeared"]})
        self.assertIn(
            "generated_operation", {gap["kind"] for gap in result["gaps"]["head"]}
        )
        self.assertIn("unexpected tokens", next(
            gap for gap in new_gaps if gap["kind"] == "parse_failure"
        )["reason"])

        report = room_review.format_report(result)
        self.assertIn("## Room query regression review (report-only)", report)
        self.assertIn("[CHANGED]", report)
        self.assertIn("[HIGH WORK]", report)
        self.assertIn("Report-only: findings and gaps are printed without failing the run.", report)

    def test_extra_nullable_announce_column_still_reviews(self):
        self._write_head()
        schema_path = self.root / room_review.SCHEMA_PREFIX / "2.json"
        document = json.loads(schema_path.read_text(encoding="utf-8"))
        document["database"]["entities"][0]["createSql"] = add_nullable_column(
            document["database"]["entities"][0]["createSql"]
        )
        schema_path.write_text(json.dumps(document), encoding="utf-8")
        self._commit("extra nullable column", tag="extra")

        result = room_review.review(self.root, "head", "extra")
        self.assertTrue(result["summary"]["schema_changed"])
        self.assertGreater(result["summary"]["schema_replayed_queries"], 0)
        self.assertEqual(result["findings"], [])

    def test_with_write_probe_is_blocked_without_mutating_fixture(self):
        database = schema_document(1, last_seen_index=True)["database"]
        schema = room_review.SchemaInfo(
            version=database["version"],
            database=database,
            fingerprint=room_review.schema_fingerprint(database),
            database_source_fingerprint="test",
            source_changed_note=None,
        )
        fixtures = room_review.FixtureCache()
        try:
            probe = room_review.probe_query(
                "WITH ignored AS (SELECT 1) DELETE FROM announces",
                schema,
                20,
                fixtures,
            )
            self.assertFalse(probe["executed"])
            self.assertIn("readonly", probe["reason"].lower())
            connection = fixtures.connection(schema, 20)
            try:
                remaining = connection.execute(
                    "SELECT COUNT(*) FROM announces"
                ).fetchone()[0]
            finally:
                connection.close()
            self.assertEqual(remaining, 20)
        finally:
            fixtures.close()

    def test_schema_change_evaluates_unchanged_write_profile(self):
        write_dao = """\
package network.columba.app.data.db.dao

@Dao
interface SampleDao {
    @Query("UPDATE announces SET peerName = :peerName WHERE lastSeenTimestamp > :cursorTimestamp")
    suspend fun updateAnnounceName(peerName: String, cursorTimestamp: Long)
}
"""
        schema_dir = self.root / room_review.SCHEMA_PREFIX
        (schema_dir / "2.json").unlink(missing_ok=True)
        self._write_schema(1, last_seen_index=True)
        self._write_database_source(1)
        self._write_dao(write_dao)
        self._commit("write base", tag="write-base")
        self._write_schema(2, last_seen_index=False)
        self._write_database_source(2)
        self._write_dao(write_dao)
        self._commit("write head", tag="write-head")

        result = room_review.review(self.root, "write-base", "write-head")
        self.assertTrue(result["summary"]["schema_changed"])
        finding = next(
            finding
            for finding in result["findings"]
            if finding["method"] == "updateAnnounceName"
        )
        self.assertEqual(finding["kind"], "schema_replay")
        self.assertEqual(finding["profile"]["kind"], "write")
        self.assertGreaterEqual(result["summary"]["profile_evaluated_queries"], 1)
        warning_kinds = {
            warning["kind"] for warning in finding["budget"]["warnings"]
        }
        self.assertIn("plan_changed", warning_kinds)

    def test_engine_mismatch_is_conspicuous_in_report_without_findings(self):
        manifest_path = self.root / "budget-manifest.json"
        manifest_path.write_text(
            json.dumps(manifest_for_test(engine="sqlite3-0.0")), encoding="utf-8"
        )
        result = room_review.review(
            self.root, "head", "head", manifest_path=manifest_path
        )
        budget_manifest = result["budget_manifest"]
        self.assertFalse(budget_manifest["engine_matches"])
        self.assertTrue(budget_manifest["fixture_matches"])
        self.assertFalse(budget_manifest["calibrated"])
        self.assertFalse(result["summary"]["budget_manifest_calibrated"])
        report = room_review.format_report(result)
        self.assertIn("ENGINE MISMATCH", report)
        self.assertIn("BUDGET CALIBRATION MISMATCH", report)
        self.assertIn("engine manifest=sqlite3-0.0 actual=", report)
        self.assertIn("Calibrated budget policies are disabled", report)

    def test_clean_unchanged_comparison_has_no_findings_or_new_gaps(self):
        result = room_review.review(self.root, "head", "head")
        summary = result["summary"]
        self.assertEqual(summary["changed_queries"], 0)
        self.assertEqual(summary["added_queries"], 0)
        self.assertEqual(summary["removed_queries"], 0)
        self.assertEqual(summary["renamed_queries"], 0)
        self.assertEqual(summary["new_gaps"], 0)
        self.assertEqual(summary["findings"], 0)
        self.assertFalse(summary["schema_changed"])
        self.assertEqual(result["gaps"]["new"], [])
        self.assertEqual(result["removed"], [])
        self.assertEqual(result["renamed"], [])

    def test_cli_json_defaults_report_only_and_strict_fails_on_findings(self):
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = room_review.main(
                ["base", "head", "--root", str(self.root), "--json"]
            )
        self.assertEqual(code, 0)
        parsed = json.loads(out.getvalue())
        self.assertTrue(parsed["findings"])
        self.assertEqual(err.getvalue(), "")

        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            strict_code = room_review.main(
                ["base", "head", "--root", str(self.root), "--strict"]
            )
        self.assertEqual(strict_code, 1)

    def test_review_applies_active_exceptions_and_reports_expired_ones(self):
        head_source = HEAD_DAO.rstrip()
        self.assertTrue(head_source.endswith("}"))
        head_source = (
            head_source[:-1]
            + "    @Query(\"SELECT destinationHash FROM announces WHERE peerName IN "
            "(SELECT peerName FROM announces WHERE peerName = :query)\")\n"
            + "    suspend fun slowLookup(query: String): List<String>\n"
            + "}\n"
        )
        self._write_dao(head_source)
        self._commit("slow lookup query", tag="extra")
        slow_query = parse_query(head_source, "slowLookup")
        base_exception = {
            "dao": SAMPLE_DAO_PATH,
            "method": slow_query.method,
            "signature": slow_query.signature,
            "owner": "query-review",
            "reason": "reviewed fixture outlier for slow nested lookup",
            "expires": "2999-12-31",
            "scenarios": ["hit_common", "hit_rare"],
        }
        manifest_path = self.root / "budget-manifest.json"

        active_document = manifest_for_test(exceptions=[base_exception])
        manifest_path.write_text(json.dumps(active_document), encoding="utf-8")
        active_result = room_review.review(
            self.root,
            "head",
            "extra",
            manifest_path=manifest_path,
            today=date(2026, 12, 21),
        )
        active_finding = next(
            finding
            for finding in active_result["findings"]
            if finding["method"] == "slowLookup"
        )
        self.assertIn(active_finding["profile"]["kind"], {"export", "paged_list"})
        active_warnings = active_finding["budget"]["warnings"]
        export_warnings = [
            warning for warning in active_warnings if warning["kind"] == "export_per_row"
        ]
        self.assertTrue(export_warnings)
        self.assertTrue(all(warning["suppressed"] for warning in export_warnings))
        self.assertTrue(
            all(warning["exception"]["owner"] == "query-review" for warning in export_warnings)
        )
        planner_warnings = [
            warning
            for warning in active_warnings
            if warning["kind"] == "planner_stats_plan_changed"
        ]
        self.assertTrue(planner_warnings)
        self.assertTrue(all(not warning["suppressed"] for warning in planner_warnings))
        self.assertGreater(active_result["summary"]["budget_exceptions_applied"], 0)
        self.assertEqual(active_result["summary"]["profile_assertion_failures"], 0)
        applied = active_result["budget_manifest"]["exceptions_applied"]
        self.assertEqual(len(applied), 1)
        self.assertEqual(applied[0]["owner"], "query-review")
        self.assertEqual(applied[0]["reason"], base_exception["reason"])
        self.assertEqual(applied[0]["expires"], "2999-12-31")
        active_report = room_review.format_report(active_result)
        self.assertIn("[EXCEPTION] export_per_row", active_report)
        self.assertIn("owner=query-review", active_report)
        self.assertIn("expires=2999-12-31", active_report)
        self.assertIn("[BUDGET WARNING] planner_stats_plan_changed", active_report)
        self.assertIn("assertion_failures=0", active_report)

        expired_exception = dict(base_exception)
        expired_exception["expires"] = "2020-01-01"
        expired_document = manifest_for_test(exceptions=[expired_exception])
        manifest_path.write_text(json.dumps(expired_document), encoding="utf-8")
        expired_result = room_review.review(
            self.root,
            "head",
            "extra",
            manifest_path=manifest_path,
            today=date(2026, 12, 21),
        )
        expired_finding = next(
            finding
            for finding in expired_result["findings"]
            if finding["method"] == "slowLookup"
        )
        expired_export_warnings = [
            warning
            for warning in expired_finding["budget"]["warnings"]
            if warning["kind"] == "export_per_row"
        ]
        self.assertTrue(expired_export_warnings)
        self.assertTrue(all(not warning["suppressed"] for warning in expired_export_warnings))
        self.assertTrue(all("expired_exception" in warning for warning in expired_export_warnings))
        self.assertEqual(expired_result["summary"]["budget_exceptions_applied"], 0)
        expired = expired_result["budget_manifest"]["exceptions_expired"]
        self.assertEqual(len(expired), 1)
        self.assertEqual(expired[0]["owner"], "query-review")
        self.assertEqual(expired[0]["expires"], "2020-01-01")
        expired_report = room_review.format_report(expired_result)
        self.assertIn("Expired manifest exceptions (not suppressing warnings)", expired_report)
        self.assertIn("expired exception ignored: owner=query-review", expired_report)
        self.assertIn("expired=2020-01-01", expired_report)
        self.assertNotIn("[EXCEPTION] export_per_row", expired_report)

    def test_migration_source_only_change_replays_unchanged_queries(self):
        self._write_head()
        self._write_database_source(2)
        db_path = self.root / room_review.DATABASE_SOURCE
        db_path.write_text(database_source(2) + "// migration-only source edit\n", encoding="utf-8")
        self._commit("migration source edit", tag="migration")
        result = room_review.review(self.root, "head", "migration")
        self.assertTrue(result["summary"]["schema_changed"])
        self.assertGreater(result["summary"]["schema_replayed_queries"], 0)
        self.assertIn(f"{room_review.DATABASE_SOURCE} changed", result["schemas"]["changes"])
        self.assertEqual(result["findings"], [])

    def test_schema_fingerprint_tracks_views(self):
        database = schema_document(1, last_seen_index=True)["database"]
        base_fp = room_review.schema_fingerprint(database)
        with_view = {
            **database,
            "views": [
                {
                    "viewName": "announce_names",
                    "createSql": "CREATE VIEW `${TABLE_NAME}` AS SELECT peerName FROM announces",
                }
            ],
        }
        self.assertNotEqual(base_fp, room_review.schema_fingerprint(with_view))

    def test_missing_revision_fails_visibly(self):
        with self.assertRaises(room_review.DiagnosticError) as ctx:
            room_review.review(self.root, "does-not-exist", "head")
        self.assertIn("unknown git revision", str(ctx.exception))

    def test_exported_schema_version_must_match_database_annotation(self):
        self._write_head()
        self._write_database_source(99)
        self._commit("mismatch", tag="mismatch")
        with self.assertRaises(room_review.DiagnosticError) as ctx:
            room_review.review(self.root, "base", "mismatch")
        self.assertIn("does not match @Database", str(ctx.exception))


class SharedFixtureTest(unittest.TestCase):
    def _mini_database(self) -> dict:
        return {
            "version": 1,
            "entities": [
                {
                    "tableName": "announces",
                    "createSql": ANNOUNCES_CREATE,
                    "indices": [
                        {
                            "name": "index_announces_lastSeenTimestamp",
                            "unique": False,
                            "createSql": LAST_SEEN_INDEX,
                        }
                    ],
                },
                {"tableName": "peer_icons", "createSql": PEER_ICONS_CREATE, "indices": []},
                {
                    "tableName": "announce_interface_sightings",
                    "createSql": SIGHTINGS_CREATE,
                    "indices": [],
                },
                {
                    "tableName": "peer_identities",
                    "createSql": PEER_IDENTITIES_CREATE,
                    "indices": [],
                },
            ],
            "setupQueries": [],
        }

    def test_fixture_families_cover_high_volume_tables_and_keep_parent_child_rows(self):
        covered = {
            table
            for family in query_fixtures.FIXTURE_FAMILIES
            for table in family["tables"]
        }
        self.assertTrue(query_fixtures.HIGH_VOLUME_TABLES.issubset(covered))
        self.assertGreaterEqual(len(query_fixtures.FIXTURE_FAMILIES), 5)
        self.assertTrue(
            any(family.get("relationships") for family in query_fixtures.FIXTURE_FAMILIES)
        )

        database = self._mini_database()
        conn_small = sqlite_support.build_database(database)
        conn_large = sqlite_support.build_database(database)
        try:
            small_counts = query_fixtures.populate_fixture(conn_small, 1000)
            large_counts = query_fixtures.populate_fixture(conn_large, 40000)

            self.assertEqual(small_counts["announces"], 1000)
            self.assertEqual(large_counts["announces"], 40000)
            self.assertEqual(small_counts["announce_interface_sightings"], 2000)
            self.assertEqual(large_counts["announce_interface_sightings"], 80000)
            self.assertEqual(small_counts["peer_identities"], 1000)
            self.assertEqual(large_counts["peer_identities"], 40000)
            self.assertGreater(large_counts["peer_icons"], small_counts["peer_icons"])

            for conn in (conn_small, conn_large):
                orphan_sightings = conn.execute(
                    "SELECT COUNT(*) FROM announce_interface_sightings s "
                    "LEFT JOIN announces a ON a.destinationHash = s.destinationHash "
                    "WHERE a.destinationHash IS NULL"
                ).fetchone()[0]
                orphan_icons = conn.execute(
                    "SELECT COUNT(*) FROM peer_icons i "
                    "LEFT JOIN announces a ON a.destinationHash = i.destinationHash "
                    "WHERE a.destinationHash IS NULL"
                ).fetchone()[0]
                self.assertEqual(orphan_sightings, 0)
                self.assertEqual(orphan_icons, 0)
                matching_announces = conn.execute(
                    "SELECT COUNT(*) FROM announces WHERE lastSeenTimestamp >= ?",
                    (query_fixtures.BASE_TIMESTAMP,),
                ).fetchone()[0]
                matching_sightings = conn.execute(
                    "SELECT COUNT(*) FROM announce_interface_sightings WHERE lastSeenTimestamp >= ?",
                    (query_fixtures.BASE_TIMESTAMP,),
                ).fetchone()[0]
                matching_identities = conn.execute(
                    "SELECT COUNT(*) FROM peer_identities WHERE lastSeenTimestamp >= ?",
                    (query_fixtures.BASE_TIMESTAMP,),
                ).fetchone()[0]
                common_peer = conn.execute(
                    "SELECT COUNT(*) FROM announces WHERE peerName = ?",
                    (query_fixtures.COMMON_PEER_NAME,),
                ).fetchone()[0]
                rare_peer = conn.execute(
                    "SELECT COUNT(*) FROM announces WHERE peerName = ?",
                    (query_fixtures.RARE_PEER_NAME,),
                ).fetchone()[0]
                mixed_case = conn.execute(
                    "SELECT COUNT(*) FROM announces WHERE peerName <> UPPER(peerName)"
                ).fetchone()[0]
                self.assertEqual(matching_announces, query_fixtures.MATCHING_ROWS)
                self.assertEqual(matching_sightings, query_fixtures.MATCHING_ROWS)
                self.assertEqual(matching_identities, query_fixtures.MATCHING_ROWS)
                self.assertEqual(common_peer, 1)
                self.assertEqual(rare_peer, 1)
                self.assertGreater(mixed_case, 0)
        finally:
            conn_small.close()
            conn_large.close()

    def test_fixture_data_is_repeatable_and_analyze_only_adds_planner_statistics(self):
        database = self._mini_database()
        conn_plain = sqlite_support.build_database(database)
        conn_analyzed = sqlite_support.build_database(database)
        try:
            plain_counts = query_fixtures.populate_fixture(conn_plain, 1000, analyze=False)
            analyzed_counts = query_fixtures.populate_fixture(conn_analyzed, 1000, analyze=True)
            self.assertEqual(plain_counts, analyzed_counts)

            fixed_sql = (
                "SELECT destinationHash, peerName, isFavorite, lastSeenTimestamp "
                "FROM announces WHERE lastSeenTimestamp >= ? ORDER BY destinationHash"
            )
            plain_rows = conn_plain.execute(
                fixed_sql, (query_fixtures.BASE_TIMESTAMP,)
            ).fetchall()
            analyzed_rows = conn_analyzed.execute(
                fixed_sql, (query_fixtures.BASE_TIMESTAMP,)
            ).fetchall()
            self.assertEqual(plain_rows, analyzed_rows)

            stat_plain = conn_plain.execute(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'sqlite_stat1'"
            ).fetchone()[0]
            stat_analyzed_rows = conn_analyzed.execute(
                "SELECT COUNT(*) FROM sqlite_stat1"
            ).fetchone()[0]
            self.assertEqual(stat_plain, 0)
            self.assertGreater(stat_analyzed_rows, 0)
        finally:
            conn_plain.close()
            conn_analyzed.close()


class QueryProfileEvaluationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls._fixtures = room_review.FixtureCache()
        cls._schema = announce_schema_info()

    @classmethod
    def tearDownClass(cls):
        cls._fixtures.close()

    def _read_connection(self, size: int = 1000, analyze: bool = False) -> sqlite3.Connection:
        connection = sqlite3.connect(
            f"{self._fixtures.path(self._schema, size, analyze=analyze).as_uri()}?mode=ro",
            uri=True,
        )
        connection.execute("PRAGMA query_only = ON")
        return connection

    def test_lookup_existence_incremental_and_export_scenarios_assert_results(self):
        point = parse_query(PROFILE_DAO_SOURCE, "pointLookup")
        point_profile = query_profiles.infer_profile(point)
        self.assertEqual(point_profile.kind, "lookup")
        self.assertTrue(point_profile.high_volume)
        point_scenarios = query_profiles.plan_scenarios(point, point_profile)
        self.assertEqual(
            [scenario.name for scenario in point_scenarios],
            ["hit_common", "hit_rare", "miss"],
        )
        connection = self._read_connection(1000)
        try:
            row_counts = {
                scenario.name: query_budgets.measure_read_scenario(
                    connection, point, scenario, interval=100, cap=50000
                )
                for scenario in point_scenarios
            }
        finally:
            connection.close()
        for metric in row_counts.values():
            self.assertTrue(metric["executed"])
            self.assertTrue(metric["expectation_ok"])
        self.assertEqual(row_counts["hit_common"]["rows"], 1)
        self.assertEqual(row_counts["hit_rare"]["rows"], 1)
        self.assertEqual(row_counts["miss"]["rows"], 0)

        existence = parse_query(PROFILE_DAO_SOURCE, "hasAnnounce")
        existence_profile = query_profiles.infer_profile(existence)
        self.assertEqual(existence_profile.kind, "existence")
        self.assertTrue(existence_profile.scalar)
        existence_scenarios = query_profiles.plan_scenarios(existence, existence_profile)
        connection = self._read_connection(1000)
        try:
            for scenario in existence_scenarios:
                metric = query_budgets.measure_read_scenario(
                    connection, existence, scenario, interval=100, cap=50000
                )
                self.assertTrue(metric["expectation_ok"], scenario.name)
        finally:
            connection.close()

        incremental = parse_query(PROFILE_DAO_SOURCE, "incrementalCount")
        incremental_profile = query_profiles.infer_profile(incremental)
        self.assertEqual(incremental_profile.kind, "incremental_count")
        incremental_scenarios = query_profiles.plan_scenarios(incremental, incremental_profile)
        self.assertEqual(
            {scenario.name for scenario in incremental_scenarios},
            {"hit_common", "early_cursor", "late_cursor", "miss"},
        )
        connection = self._read_connection(1000)
        try:
            for scenario in incremental_scenarios:
                metric = query_budgets.measure_read_scenario(
                    connection, incremental, scenario, interval=100, cap=50000
                )
                self.assertTrue(metric["expectation_ok"], scenario.name)
        finally:
            connection.close()

        export = parse_query(PROFILE_DAO_SOURCE, "exportPeers")
        export_profile = query_profiles.infer_profile(export)
        self.assertEqual((export_profile.kind, export_profile.mode), ("export", "row_export"))
        export_scenarios = query_profiles.plan_scenarios(export, export_profile)
        self.assertEqual(
            [scenario.name for scenario in export_scenarios],
            ["hit_common", "hit_rare", "miss"],
        )
        small_conn = self._read_connection(1000)
        large_conn = self._read_connection(40000)
        try:
            rare_by_size = {}
            for size, connection in ((1000, small_conn), (40000, large_conn)):
                metrics = {
                    scenario.name: query_budgets.measure_read_scenario(
                        connection, export, scenario, interval=100, cap=50000
                    )
                    for scenario in export_scenarios
                }
                for metric in metrics.values():
                    self.assertTrue(metric["expectation_ok"])
                self.assertEqual(metrics["hit_common"]["rows"], size)
                self.assertEqual(metrics["hit_rare"]["rows"], 2)
                self.assertEqual(metrics["miss"]["rows"], 0)
                rare_by_size[size] = metrics["hit_rare"]["rows"]
            self.assertEqual(rare_by_size[1000], rare_by_size[40000])
        finally:
            small_conn.close()
            large_conn.close()

    def test_paged_list_scenarios_cover_nullable_lists_and_cursors(self):
        cursor_record = parse_query(PROFILE_DAO_SOURCE, "pageAnnounces")
        cursor_profile = query_profiles.infer_profile(cursor_record)
        self.assertEqual(cursor_profile.kind, "paged_list")
        self.assertTrue(
            any(feature.startswith("cursor_parameters=") for feature in cursor_profile.features)
        )
        cursor_scenarios = query_profiles.plan_scenarios(cursor_record, cursor_profile)
        self.assertEqual(
            {scenario.name for scenario in cursor_scenarios},
            {"hit_common", "miss", "early_cursor", "late_cursor"},
        )
        connection = self._read_connection(1000)
        try:
            for scenario in cursor_scenarios:
                metric = query_budgets.measure_read_scenario(
                    connection, cursor_record, scenario, interval=100, cap=50000
                )
                self.assertTrue(metric["expectation_ok"], scenario.name)
                if scenario.name == "miss":
                    self.assertEqual(metric["rows"], 0)
                if scenario.name == "late_cursor":
                    self.assertGreater(metric["rows"], 0)
        finally:
            connection.close()

        batch_record = parse_query(PROFILE_DAO_SOURCE, "announceBatch")
        batch_profile = query_profiles.infer_profile(batch_record)
        self.assertEqual((batch_profile.kind, batch_profile.mode), ("paged_list", "paged_list"))
        for size in query_fixtures.FIXTURE_SIZES:
            batch_scenarios = query_profiles.plan_scenarios(
                batch_record, batch_profile, fixture_size=size
            )
            late = next(
                scenario
                for scenario in batch_scenarios
                if scenario.name == "late_cursor"
            )
            self.assertEqual(late.params["offset"], size // 2)
            self.assertEqual(late.params["limit"], 5)
            connection = self._read_connection(size)
            try:
                metric = query_budgets.measure_read_scenario(
                    connection, batch_record, late, interval=100, cap=50000
                )
            finally:
                connection.close()
            self.assertTrue(metric["expectation_ok"], size)
            self.assertEqual(metric["rows"], 5)

        filter_record = parse_query(PROFILE_DAO_SOURCE, "filterPage")
        filter_profile = query_profiles.infer_profile(filter_record)
        self.assertEqual(filter_profile.kind, "paged_list")
        self.assertIn("nullable_parameters=isFavorite", filter_profile.features)
        self.assertIn("in_list_parameters=nodeTypes", filter_profile.features)
        filter_scenarios = query_profiles.plan_scenarios(filter_record, filter_profile)
        scenario_names = {scenario.name for scenario in filter_scenarios}
        self.assertEqual(
            scenario_names,
            {
                "hit_common",
                "miss",
                "null_value",
                "non_null_value",
                "small_in",
                "large_in",
            },
        )
        connection = self._read_connection(1000)
        try:
            for scenario in filter_scenarios:
                metric = query_budgets.measure_read_scenario(
                    connection, filter_record, scenario, interval=100, cap=50000
                )
                self.assertTrue(metric["expectation_ok"], scenario.name)
                if scenario.name in {"hit_common", "null_value", "non_null_value", "small_in"}:
                    self.assertGreater(metric["rows"], 0)
        finally:
            connection.close()

    def test_profile_assertion_failure_is_reported_and_not_suppressible_by_exception(self):
        point = parse_query(PROFILE_DAO_SOURCE, "pointLookup")
        profile = query_profiles.infer_profile(point)
        miss = next(
            scenario
            for scenario in query_profiles.plan_scenarios(point, profile)
            if scenario.name == "miss"
        )
        wrong = query_profiles.Scenario(
            name="wrong_miss",
            params=miss.params,
            expectation="rows_positive",
            description="deliberate wrong expectation to prove assertion failures surface",
        )
        connection = self._read_connection(1000)
        try:
            metric = query_budgets.measure_read_scenario(
                connection, point, wrong, interval=100, cap=50000
            )
        finally:
            connection.close()
        self.assertEqual(metric["rows"], 0)
        self.assertFalse(metric["expectation_ok"])

        metrics = {
            "unanalyzed": {"1000": {"wrong_miss": metric}},
            "planner_stats": {"1000": {"wrong_miss": metric}},
        }
        manifest = manifest_for_test(
            exceptions=[
                {
                    "dao": SAMPLE_DAO_PATH,
                    "method": point.method,
                    "signature": point.signature,
                    "owner": "query-review",
                    "reason": "test exception should not suppress failed assertions",
                    "expires": "2999-12-31",
                    "scenarios": ["wrong_miss"],
                }
            ]
        )
        warnings = query_budgets.budget_warnings_for_profile(profile, metrics, manifest=manifest)
        assertion_warnings = [
            warning for warning in warnings if warning["kind"] == "profile_assertion_failed"
        ]
        self.assertEqual(len(assertion_warnings), 2)
        self.assertTrue(all(not warning["suppressible"] for warning in assertion_warnings))
        warnings, applied, _ = query_budgets.apply_exceptions(
            manifest, point, warnings, today=date(2026, 12, 21)
        )
        self.assertEqual(applied, [])
        self.assertTrue(all(not warning["suppressed"] for warning in assertion_warnings))

    def test_active_identity_scoped_queries_resolve_filtered_table_not_scalar_subquery(self):
        schema = active_identity_schema_info()
        contact = parse_query(
            ACTIVE_IDENTITY_CONTACT_DAO_SOURCE,
            "getContactForActiveIdentity",
            ACTIVE_IDENTITY_CONTACT_DAO_PATH,
        )
        contact_profile = query_profiles.infer_profile(contact)
        self.assertEqual((contact_profile.kind, contact_profile.mode), ("lookup", "lookup"))
        contact_scenarios = query_profiles.plan_scenarios(contact, contact_profile)
        self.assertEqual(
            [scenario.name for scenario in contact_scenarios],
            ["hit_common", "hit_rare", "miss"],
        )
        contact_params = {
            scenario.name: scenario.params["destinationHash"]
            for scenario in contact_scenarios
        }
        self.assertEqual(contact_params["hit_common"], query_fixtures.destination_hash(0))
        self.assertEqual(contact_params["hit_rare"], query_fixtures.destination_hash(8))
        connection = sqlite3.connect(
            f"{self._fixtures.path(schema, 1000).as_uri()}?mode=ro",
            uri=True,
        )
        try:
            contact_metrics = {
                scenario.name: query_budgets.measure_read_scenario(
                    connection, contact, scenario, interval=100, cap=50000
                )
                for scenario in contact_scenarios
            }
        finally:
            connection.close()
        self.assertTrue(contact_metrics["hit_common"]["expectation_ok"], "hit_common")
        self.assertTrue(contact_metrics["hit_rare"]["expectation_ok"], "hit_rare")
        self.assertEqual(contact_metrics["hit_common"]["rows"], 1)
        self.assertEqual(contact_metrics["hit_rare"]["rows"], 1)
        self.assertEqual(contact_metrics["miss"]["rows"], 0)

        conversation = parse_query(
            ACTIVE_IDENTITY_CONVERSATION_DAO_SOURCE,
            "updatePeerNameForActiveIdentity",
            ACTIVE_IDENTITY_CONVERSATION_DAO_PATH,
        )
        conversation_profile = query_profiles.infer_profile(conversation)
        self.assertEqual(
            (conversation_profile.kind, conversation_profile.mode),
            ("write", "write"),
        )
        conversation_scenarios = query_profiles.plan_scenarios(
            conversation, conversation_profile
        )
        snapshot = self._fixtures.path(
            schema, query_fixtures.WRITE_FIXTURE_SIZE, analyze=False
        )
        for scenario in conversation_scenarios:
            metric = query_budgets.measure_write_scenario(
                snapshot,
                conversation,
                scenario,
                interval=100,
                cap=query_budgets.load_manifest()["write_probe_cap_callbacks"],
            )
            self.assertTrue(metric["expectation_ok"], scenario.name)
            if scenario.name == "miss":
                self.assertEqual(metric["affected_rows"], 0)
            else:
                self.assertEqual(metric["affected_rows"], 1)

    def test_planner_statistics_pass_reports_plan_changes(self):
        record = parse_query(PROFILE_DAO_SOURCE, "slowLookup")
        profile = query_profiles.infer_profile(record)
        scenarios = query_profiles.plan_scenarios(record, profile)
        metrics = {"unanalyzed": {"1000": {}}, "planner_stats": {"1000": {}}}
        for analyze, pass_name in ((False, "unanalyzed"), (True, "planner_stats")):
            connection = self._read_connection(1000, analyze=analyze)
            try:
                for scenario in scenarios:
                    metrics[pass_name]["1000"][scenario.name] = (
                        query_budgets.measure_read_scenario(
                            connection, record, scenario, interval=100, cap=50000
                        )
                    )
            finally:
                connection.close()
        self.assertNotEqual(
            metrics["unanalyzed"]["1000"]["hit_common"]["plan"],
            metrics["planner_stats"]["1000"]["hit_common"]["plan"],
        )
        warnings = query_budgets.budget_warnings_for_profile(
            profile, metrics, manifest=manifest_for_test()
        )
        plan_warnings = [
            warning
            for warning in warnings
            if warning["kind"] == "planner_stats_plan_changed"
        ]
        self.assertTrue(plan_warnings)
        self.assertTrue(all(not warning["suppressible"] for warning in plan_warnings))
        self.assertTrue(
            any(
                "SEARCH" in step.upper()
                for warning in plan_warnings
                for step in warning["actual"]
            )
        )

    def test_write_probe_affects_rows_tracks_wal_and_leaves_snapshots_isolated(self):
        record = parse_query(PROFILE_DAO_SOURCE, "deleteAnnounce")
        profile = query_profiles.infer_profile(record)
        self.assertEqual((profile.kind, profile.mode), ("write", "write"))
        self.assertTrue(profile.high_volume)
        scenarios = query_profiles.plan_scenarios(record, profile)
        self.assertEqual(
            [scenario.name for scenario in scenarios], ["hit_common", "hit_rare", "miss"]
        )
        for analyze in (False, True):
            snapshot = self._fixtures.path(
                self._schema, query_fixtures.WRITE_FIXTURE_SIZE, analyze=analyze
            )
            digest_before = hashlib.sha256(snapshot.read_bytes()).hexdigest()
            metrics = {}
            for scenario in scenarios:
                metric = query_budgets.measure_write_scenario(
                    snapshot,
                    record,
                    scenario,
                    interval=100,
                    cap=self._manifest_write_cap(),
                )
                metrics[scenario.name] = metric
                self.assertTrue(metric["executed"])
                self.assertTrue(metric["expectation_ok"], scenario.name)
                self.assertEqual(metric["transactions"], 1)
                self.assertTrue(metric["committed"])
                if scenario.name == "miss":
                    self.assertEqual(metric["affected_rows"], 0)
                    self.assertFalse(metric["committed_effect"])
                    self.assertEqual(metric["wal_growth_bytes"], 0)
                else:
                    self.assertEqual(metric["affected_rows"], 1)
                    self.assertTrue(metric["committed_effect"])
                    self.assertGreater(metric["wal_growth_bytes"], 0)
            digest_after = hashlib.sha256(snapshot.read_bytes()).hexdigest()
            self.assertEqual(digest_before, digest_after)
            connection = sqlite3.connect(f"{snapshot.as_uri()}?mode=ro", uri=True)
            try:
                count = connection.execute("SELECT COUNT(*) FROM announces").fetchone()[0]
            finally:
                connection.close()
            self.assertEqual(count, query_fixtures.WRITE_FIXTURE_SIZE)

    @staticmethod
    def _manifest_write_cap() -> int:
        return query_budgets.load_manifest()["write_probe_cap_callbacks"]

    def test_historical_dropped_index_regression_and_fixed_export_false_positives(self):
        record = parse_query(PROFILE_DAO_SOURCE, "incrementalCount")
        profile = query_profiles.infer_profile(record)
        manifest = manifest_for_test()
        base_schema = announce_schema_info(version=1, last_seen_index=True)
        head_schema = announce_schema_info(version=2, last_seen_index=False)
        head_fixtures = room_review.FixtureCache()
        try:
            base_metrics = room_review._measure_profile_metrics(
                record, profile, base_schema, self._fixtures, manifest
            )
            head_metrics = room_review._measure_profile_metrics(
                record, profile, head_schema, head_fixtures, manifest
            )
            for metrics in (base_metrics, head_metrics):
                for by_size in metrics.values():
                    for scenario_metrics in by_size.values():
                        for metric in scenario_metrics.values():
                            self.assertTrue(metric["expectation_ok"])

            warnings = query_budgets.budget_warnings_for_profile(
                profile,
                head_metrics,
                manifest=manifest,
                base_profile=profile,
                base_metrics=base_metrics,
            )
            kinds = {warning["kind"] for warning in warnings}
            self.assertIn("fixed_scaling", kinds)
            self.assertIn("fixed_base_threshold", kinds)
            self.assertIn("plan_changed", kinds)
            self.assertNotIn("profile_assertion_failed", kinds)
            self.assertNotIn("budget_uncalibrated", kinds)
            scaling = next(
                warning
                for warning in warnings
                if warning["kind"] == "fixed_scaling"
                and warning["scenario"] == "hit_common"
                and warning["pass"] == "unanalyzed"
            )
            self.assertGreater(
                scaling["actual"]["callbacks"],
                scaling["limit"]["ratio"] * scaling["actual"]["small_callbacks"],
            )
            self.assertGreater(
                scaling["actual"]["callbacks"] - scaling["actual"]["small_callbacks"],
                scaling["limit"]["delta_callbacks"],
            )
            base_threshold = next(
                warning
                for warning in warnings
                if warning["kind"] == "fixed_base_threshold"
                and warning["scenario"] == "hit_common"
                and warning["pass"] == "unanalyzed"
            )
            self.assertGreater(base_threshold["actual"]["delta"], 100)
            self.assertGreater(
                base_threshold["actual"]["head_callbacks"],
                base_threshold["limit"]["ratio"] * base_threshold["actual"]["base_callbacks"],
            )

            lookup = parse_query(PROFILE_DAO_SOURCE, "pointLookup")
            lookup_profile = query_profiles.infer_profile(lookup)
            lookup_metrics = room_review._measure_profile_metrics(
                lookup, lookup_profile, head_schema, head_fixtures, manifest
            )
            lookup_warnings = query_budgets.budget_warnings_for_profile(
                lookup_profile, lookup_metrics, manifest=manifest
            )
            self.assertEqual(lookup_warnings, [])

            export = parse_query(PROFILE_DAO_SOURCE, "exportAllRows")
            export_profile = query_profiles.infer_profile(export)
            self.assertEqual((export_profile.kind, export_profile.mode), ("export", "row_export"))
            export_metrics = room_review._measure_profile_metrics(
                export, export_profile, head_schema, head_fixtures, manifest
            )
            export_warnings = query_budgets.budget_warnings_for_profile(
                export_profile, export_metrics, manifest=manifest
            )
            self.assertEqual(
                [
                    warning
                    for warning in export_warnings
                    if warning["kind"].startswith("export_")
                ],
                [],
            )
        finally:
            head_fixtures.close()


class QueryBudgetManifestTest(unittest.TestCase):
    def _write_json(self, root: Path, document: dict) -> Path:
        path = root / "manifest.json"
        path.write_text(json.dumps(document), encoding="utf-8")
        return path

    def test_default_manifest_shape_and_malformed_manifest_failures(self):
        manifest = query_budgets.load_manifest()
        self.assertEqual(manifest["manifest_version"], 1)
        self.assertEqual(manifest["fixture_version"], query_fixtures.FIXTURE_VERSION)
        self.assertEqual(manifest["engine"], "sqlite3-3.46")
        expected_policies = {
            "lookup:lookup",
            "existence:existence",
            "paged_list:paged_list",
            "incremental_count:incremental_count",
            "export:row_export",
            "export:intentional_scan",
            "write:write",
        }
        self.assertTrue(expected_policies.issubset(manifest["policies"]))
        self.assertTrue(manifest["exceptions"])
        for exception in manifest["exceptions"]:
            self.assertTrue(exception["owner"].strip())
            self.assertTrue(exception["reason"].strip())
            date.fromisoformat(exception["expires"])

        base_document = json.loads(
            query_budgets.DEFAULT_MANIFEST_PATH.read_text(encoding="utf-8")
        )
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)

            missing_owner = json.loads(json.dumps(base_document))
            del missing_owner["exceptions"][0]["owner"]
            with self.assertRaises(query_budgets.DiagnosticError) as ctx:
                query_budgets.load_manifest(self._write_json(root, missing_owner))
            self.assertIn("owner", str(ctx.exception))

            invalid_expiry = json.loads(json.dumps(base_document))
            invalid_expiry["exceptions"][0]["expires"] = "soon"
            with self.assertRaises(query_budgets.DiagnosticError) as ctx:
                query_budgets.load_manifest(self._write_json(root, invalid_expiry))
            self.assertIn("invalid expiry date", str(ctx.exception))

            missing_threshold = json.loads(json.dumps(base_document))
            del missing_threshold["policies"]["lookup:lookup"]["scaling_ratio"]
            with self.assertRaises(query_budgets.DiagnosticError) as ctx:
                query_budgets.load_manifest(self._write_json(root, missing_threshold))
            self.assertIn("requires 'scaling_ratio'", str(ctx.exception))

            string_threshold = json.loads(json.dumps(base_document))
            string_threshold["policies"]["lookup:lookup"]["scaling_ratio"] = "3.0"
            with self.assertRaises(query_budgets.DiagnosticError) as ctx:
                query_budgets.load_manifest(self._write_json(root, string_threshold))
            self.assertIn("must be a number", str(ctx.exception))

            unknown_policy = json.loads(json.dumps(base_document))
            unknown_policy["policies"]["mystery:policy"] = {
                "small_callbacks_ceiling": 1
            }
            with self.assertRaises(query_budgets.DiagnosticError) as ctx:
                query_budgets.load_manifest(self._write_json(root, unknown_policy))
            self.assertIn("unknown policy", str(ctx.exception))

            for bad_number in (float("inf"), float("nan")):
                non_finite = json.loads(json.dumps(base_document))
                non_finite["policies"]["lookup:lookup"]["scaling_ratio"] = bad_number
                with self.assertRaises(query_budgets.DiagnosticError) as ctx:
                    query_budgets.load_manifest(self._write_json(root, non_finite))
                self.assertIn("finite", str(ctx.exception))

    def test_fixed_export_write_and_cap_threshold_warnings(self):
        manifest = manifest_for_test()
        point = parse_query(PROFILE_DAO_SOURCE, "pointLookup")
        lookup_profile = query_profiles.infer_profile(point)
        self.assertEqual(lookup_profile.kind, "lookup")

        over = {
            "unanalyzed": {
                "1000": {"hit_common": fake_metric(callbacks=150, rows=1, plan=["SEARCH"])},
                "40000": {"hit_common": fake_metric(callbacks=600, rows=1, plan=["SCAN"])},
            },
            "planner_stats": {
                "1000": {"hit_common": fake_metric(callbacks=150, rows=1, plan=["SEARCH"])},
                "40000": {"hit_common": fake_metric(callbacks=600, rows=1, plan=["SCAN"])},
            },
        }
        warnings = query_budgets.budget_warnings_for_profile(
            lookup_profile, over, manifest=manifest
        )
        kinds = {warning["kind"] for warning in warnings}
        self.assertIn("fixed_small_ceiling", kinds)
        self.assertIn("fixed_scaling", kinds)
        self.assertEqual(
            sum(1 for warning in warnings if warning["kind"] == "fixed_scaling"), 2
        )

        base = {
            "unanalyzed": {
                "1000": {"hit_common": fake_metric(callbacks=20, rows=1, plan=["SEARCH"])},
                "40000": {"hit_common": fake_metric(callbacks=20, rows=1, plan=["SEARCH"])},
            },
            "planner_stats": {
                "1000": {"hit_common": fake_metric(callbacks=20, rows=1, plan=["SEARCH"])},
                "40000": {"hit_common": fake_metric(callbacks=20, rows=1, plan=["SEARCH"])},
            },
        }
        head = {
            "unanalyzed": {
                "1000": {"hit_common": fake_metric(callbacks=30, rows=1, plan=["SEARCH"])},
                "40000": {"hit_common": fake_metric(callbacks=250, rows=1, plan=["SEARCH"])},
            },
            "planner_stats": {
                "1000": {"hit_common": fake_metric(callbacks=30, rows=1, plan=["SEARCH"])},
                "40000": {"hit_common": fake_metric(callbacks=250, rows=1, plan=["SEARCH"])},
            },
        }
        warnings = query_budgets.budget_warnings_for_profile(
            lookup_profile, head, manifest=manifest, base_profile=lookup_profile, base_metrics=base
        )
        kinds = {warning["kind"] for warning in warnings}
        self.assertIn("fixed_scaling", kinds)
        self.assertIn("fixed_base_threshold", kinds)
        base_warning = next(
            warning for warning in warnings if warning["kind"] == "fixed_base_threshold"
        )
        self.assertEqual(base_warning["actual"]["delta"], 230)
        self.assertEqual(base_warning["actual"]["head_callbacks"], 250)

        quiet = {
            "unanalyzed": {
                "1000": {"hit_common": fake_metric(callbacks=20, rows=1, plan=["SEARCH"])},
                "40000": {"hit_common": fake_metric(callbacks=40, rows=1, plan=["SEARCH"])},
            },
            "planner_stats": {
                "1000": {"hit_common": fake_metric(callbacks=20, rows=1, plan=["SEARCH"])},
                "40000": {"hit_common": fake_metric(callbacks=40, rows=1, plan=["SEARCH"])},
            },
        }
        self.assertEqual(
            query_budgets.budget_warnings_for_profile(
                lookup_profile, quiet, manifest=manifest,
                base_profile=lookup_profile, base_metrics=base,
            ),
            [],
        )

        export_profile = query_profiles.Profile(
            kind="export",
            mode="row_export",
            tables=("announces",),
            high_volume=True,
            scalar=False,
            features=(),
            reason="test export",
        )
        export_scenarios = {
            "hit_common": fake_metric(callbacks=30000, rows=1000, plan=["SCAN"]),
            "big_rows": fake_metric(callbacks=50000, rows=1000, plan=["SCAN"]),
            "hit_rare": fake_metric(callbacks=3000, rows=1, plan=["SCAN"]),
            "miss": fake_metric(callbacks=50000, rows=0, plan=["SCAN"]),
            "miss_small": fake_metric(callbacks=30000, rows=0, plan=["SCAN"]),
        }
        export_metrics = {
            "unanalyzed": {"1000": dict(export_scenarios)},
            "planner_stats": {"1000": dict(export_scenarios)},
        }
        warnings = query_budgets.budget_warnings_for_profile(
            export_profile, export_metrics, manifest=manifest
        )
        export_kinds = {warning["kind"] for warning in warnings}
        self.assertEqual(
            export_kinds,
            {"export_per_row", "export_absolute", "export_zero_row_absolute"},
        )
        absolute = next(warning for warning in warnings if warning["kind"] == "export_absolute")
        self.assertEqual(absolute["actual"], 50000)
        self.assertEqual(absolute["limit"], 40000)
        per_row = next(warning for warning in warnings if warning["kind"] == "export_per_row")
        self.assertEqual(per_row["actual"], 3000.0)
        self.assertEqual(per_row["limit"], 2048.0)
        zero = next(warning for warning in warnings if warning["kind"] == "export_zero_row_absolute")
        self.assertEqual(zero["actual"], 50000)

        scan_profile = query_profiles.Profile(
            kind="export",
            mode="intentional_scan",
            tables=("announces",),
            high_volume=True,
            scalar=True,
            features=(),
            reason="test intentional scan",
        )
        scan_metrics = {
            "unanalyzed": {"1000": {"hit_common": fake_metric(callbacks=1000, rows=1, plan=["SCAN"])}},
            "planner_stats": {"1000": {"hit_common": fake_metric(callbacks=1000, rows=1, plan=["SCAN"])}},
        }
        scan_warnings = query_budgets.budget_warnings_for_profile(
            scan_profile, scan_metrics, manifest=manifest
        )
        self.assertEqual(scan_warnings, [])

        write_profile = query_profiles.Profile(
            kind="write",
            mode="write",
            tables=("announces",),
            high_volume=True,
            scalar=False,
            features=(),
            reason="test write",
        )
        write_metric = fake_metric(
            callbacks=600,
            rows=0,
            plan=["SEARCH"],
            affected_rows=1,
            committed_effect=True,
            wal_growth_bytes=600000,
        )
        write_metrics = {
            "unanalyzed": {"1000": {"hit_common": write_metric}},
            "planner_stats": {"1000": {"hit_common": write_metric}},
        }
        warnings = query_budgets.budget_warnings_for_profile(
            write_profile, write_metrics, manifest=manifest
        )
        write_kinds = {warning["kind"] for warning in warnings}
        self.assertEqual(write_kinds, {"write_callbacks", "write_wal_growth"})
        self.assertEqual(
            next(warning for warning in warnings if warning["kind"] == "write_callbacks")["limit"],
            500,
        )
        self.assertEqual(
            next(warning for warning in warnings if warning["kind"] == "write_wal_growth")["limit"],
            524288,
        )

        capped_metrics = {
            "unanalyzed": {
                "1000": {
                    "hit_common": fake_metric(
                        callbacks=50000,
                        rows=0,
                        capped=True,
                        expectation_ok=None,
                        plan=["SEARCH"],
                    )
                }
            },
            "planner_stats": {
                "1000": {
                    "hit_common": fake_metric(
                        callbacks=50000,
                        rows=0,
                        capped=True,
                        expectation_ok=None,
                        plan=["SEARCH"],
                    )
                }
            },
        }
        capped_warnings = query_budgets.budget_warnings_for_profile(
            lookup_profile, capped_metrics, manifest=manifest
        )
        capped_kinds = [warning["kind"] for warning in capped_warnings]
        self.assertIn("probe_capped", capped_kinds)
        self.assertNotIn("profile_assertion_failed", capped_kinds)
        capped = next(warning for warning in capped_warnings if warning["kind"] == "probe_capped")
        self.assertEqual(capped["limit"], manifest["probe_cap_callbacks"])
        self.assertEqual(capped["actual"], 50000)

    def test_exceptions_suppress_active_outliers_and_expired_ones_stay_visible(self):
        manifest_base = manifest_for_test()
        point = parse_query(PROFILE_DAO_SOURCE, "pointLookup")
        profile = query_profiles.infer_profile(point)
        outlier_metrics = {
            "unanalyzed": {
                "1000": {"hit_common": fake_metric(callbacks=150, rows=1, plan=["SEARCH"])},
                "40000": {"hit_common": fake_metric(callbacks=600, rows=1, plan=["SCAN"])},
            },
            "planner_stats": {
                "1000": {"hit_common": fake_metric(callbacks=150, rows=1, plan=["SEARCH"])},
                "40000": {"hit_common": fake_metric(callbacks=600, rows=1, plan=["SCAN"])},
            },
        }
        exception = {
            "dao": SAMPLE_DAO_PATH,
            "method": point.method,
            "signature": point.signature,
            "owner": "query-review",
            "reason": "reviewed fixture outlier debt",
            "expires": "2999-12-31",
            "scenarios": ["hit_common"],
        }
        active_manifest = manifest_for_test(exceptions=[exception])
        warnings = query_budgets.budget_warnings_for_profile(
            profile, outlier_metrics, manifest=active_manifest
        )
        self.assertTrue(warnings)
        warnings, applied, expired = query_budgets.apply_exceptions(
            active_manifest, point, warnings, today=date(2026, 12, 21)
        )
        self.assertEqual(len(applied), 1)
        self.assertEqual(applied[0]["owner"], "query-review")
        self.assertEqual(applied[0]["reason"], "reviewed fixture outlier debt")
        self.assertEqual(applied[0]["expires"], "2999-12-31")
        self.assertEqual(expired, [])
        self.assertTrue(all(warning["suppressed"] for warning in warnings))
        self.assertTrue(all(warning["exception"] for warning in warnings))

        expired_exception = dict(exception)
        expired_exception["expires"] = "2020-01-01"
        expired_manifest = manifest_for_test(exceptions=[expired_exception])
        warnings = query_budgets.budget_warnings_for_profile(
            profile, outlier_metrics, manifest=expired_manifest
        )
        warnings, applied, expired = query_budgets.apply_exceptions(
            expired_manifest, point, warnings, today=date(2026, 12, 21)
        )
        self.assertEqual(applied, [])
        self.assertEqual(len(expired), 1)
        self.assertEqual(expired[0]["expires"], "2020-01-01")
        self.assertTrue(all(not warning["suppressed"] for warning in warnings))
        self.assertTrue(all("expired_exception" in warning for warning in warnings))
        self.assertEqual(warnings[0]["expired_exception"]["owner"], "query-review")

        scoped_exception = dict(exception)
        scoped_exception["scenarios"] = ["hit_rare"]
        scoped_manifest = manifest_for_test(exceptions=[scoped_exception])
        warnings = query_budgets.budget_warnings_for_profile(
            profile, outlier_metrics, manifest=scoped_manifest
        )
        warnings, applied, expired = query_budgets.apply_exceptions(
            scoped_manifest, point, warnings, today=date(2026, 12, 21)
        )
        self.assertEqual(applied, [])
        self.assertEqual(expired, [])
        self.assertTrue(all(not warning["suppressed"] for warning in warnings))

    def test_engine_and_fixture_mismatch_are_uncalibrated_and_non_suppressible(self):
        point = parse_query(PROFILE_DAO_SOURCE, "pointLookup")
        profile = query_profiles.infer_profile(point)
        quiet_metrics = {
            "unanalyzed": {
                "1000": {"hit_common": fake_metric(callbacks=10, rows=1, plan=["SEARCH"])},
                "40000": {"hit_common": fake_metric(callbacks=10, rows=1, plan=["SEARCH"])},
            },
            "planner_stats": {
                "1000": {"hit_common": fake_metric(callbacks=10, rows=1, plan=["SEARCH"])},
                "40000": {"hit_common": fake_metric(callbacks=10, rows=1, plan=["SEARCH"])},
            },
        }
        exception = {
            "dao": SAMPLE_DAO_PATH,
            "method": point.method,
            "signature": point.signature,
            "owner": "query-review",
            "reason": "cannot mask an uncalibrated engine",
            "expires": "2999-12-31",
        }
        engine_manifest = manifest_for_test(exceptions=[exception], engine="sqlite3-0.0")
        warnings = query_budgets.budget_warnings_for_profile(
            profile, quiet_metrics, manifest=engine_manifest
        )
        uncalibrated = [
            warning for warning in warnings if warning["kind"] == "budget_uncalibrated"
        ]
        self.assertEqual(len(uncalibrated), 1)
        self.assertFalse(uncalibrated[0]["suppressible"])
        self.assertEqual(uncalibrated[0]["actual"]["engine"], query_budgets.current_engine())
        self.assertEqual(uncalibrated[0]["limit"]["engine"], "sqlite3-0.0")
        warnings, applied, _ = query_budgets.apply_exceptions(
            engine_manifest, point, warnings, today=date(2026, 12, 21)
        )
        self.assertEqual(applied, [])
        self.assertTrue(all(not warning["suppressed"] for warning in warnings))

        fixture_manifest = manifest_for_test(
            exceptions=[exception], fixture_version="unreviewed-fixture"
        )
        warnings = query_budgets.budget_warnings_for_profile(
            profile, quiet_metrics, manifest=fixture_manifest
        )
        mismatch = next(
            warning for warning in warnings if warning["kind"] == "budget_uncalibrated"
        )
        self.assertIn("fixture", mismatch["detail"])
        self.assertEqual(mismatch["actual"]["fixture_version"], query_fixtures.FIXTURE_VERSION)
        self.assertEqual(mismatch["limit"]["fixture_version"], "unreviewed-fixture")


if __name__ == "__main__":
    unittest.main()
