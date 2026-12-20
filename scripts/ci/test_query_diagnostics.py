"""Unit tests for the host SQLite query diagnostics (stdlib unittest).

Run: python3 -m unittest discover -s scripts/ci -p 'test_*.py'
Wired into CI through the `budgetTests` finalizer of `cpdCheck`.

These tests pin the report-only prototypes independently of the repository's
current DAO/schema state: the map diagnostic's correctness and scaling
comparison, and the Room query review's changed/added/removed/renamed queries,
schema replay, parser/generated-query gaps, and visible tool failures.
"""

import contextlib
import io
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

DIAGNOSTICS = Path(__file__).resolve().parent.parent / "diagnostics"
sys.path.insert(0, str(DIAGNOSTICS))

import kotlin_queries as kotlin
import map_query_scaling as map_scaling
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


if __name__ == "__main__":
    unittest.main()
