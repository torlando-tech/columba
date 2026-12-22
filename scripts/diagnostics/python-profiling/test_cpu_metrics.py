import copy
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from cpu_metrics import (
    compute_interval,
    count_log_severities,
    parse_dbinfo,
    parse_epoch_log_window,
    parse_epoch_oldest_retained,
    parse_logcat_events,
    parse_proc_io,
    parse_proc_stat,
    parse_uptime,
    summarize_ns,
)


def _marker_counts(**overrides):
    counts = parse_logcat_events("")
    counts.update(overrides)
    counts["storage_failures_cumulative_max_in_window"] = counts.pop(
        "storage_failures_cumulative"
    )
    counts["python_dropped_cumulative_max_in_window"] = counts.pop(
        "python_dropped_cumulative"
    )
    return counts


def make_logs(
    counts=None,
    *,
    covered=True,
    earliest_retained=999.0,
    start_epoch=1000.0,
    end_epoch=1060.0,
    malformed=0,
    bounded_succeeded=True,
):
    counts = counts if counts is not None else _marker_counts(incoming_processing=10)
    issues = []
    if not covered:
        issues.append("log_buffer_precedes_window_start")
    if malformed:
        issues.append(f"logcat_malformed_lines:{malformed}")
    if not bounded_succeeded:
        issues.append("bounded_logcat_read_failed")
    return {
        "counts": counts,
        "window": {
            "start_epoch": start_epoch,
            "end_epoch": end_epoch,
            "bounded_read_succeeded": bounded_succeeded,
            "parsed_lines": 10 if bounded_succeeded else 0,
            "in_window_lines": 10 if bounded_succeeded else 0,
            "before_window_lines": 0,
            "after_window_lines": 0,
            "malformed_lines": malformed,
            "ignored_headers": 0,
            "first_timestamp_epoch": start_epoch + 1.0 if bounded_succeeded else None,
            "last_timestamp_epoch": end_epoch - 1.0 if bounded_succeeded else None,
        },
        "coverage": {
            "uid": 10123,
            "window_start_epoch": start_epoch,
            "window_end_epoch": end_epoch,
            "earliest_retained_epoch": earliest_retained,
            "covered": covered,
            "issues": issues,
        },
        "issues": issues,
    }


def make_positive_snapshots():
    start = {
        "uptime_s": 1000.0,
        "epoch_s": 1000.1,
        "uid": 10123,
        "clk_tck": 100,
        "processes": {
            "app": {
                "pid": 1001,
                "stat_ticks": {"user": 100, "system": 50},
                "io": {
                    "rchar": 1_000_000,
                    "wchar": 1_000_000,
                    "read_bytes": 1000,
                    "write_bytes": 2000,
                },
            },
            "service": {
                "pid": 1002,
                "stat_ticks": {"user": 200, "system": 40},
                "io": {
                    "rchar": 500_000,
                    "wchar": 250_000,
                    "read_bytes": 500,
                    "write_bytes": 1000,
                },
            },
        },
        "db_pools": [
            {
                "pid": 1001,
                "process_name": "network.columba.app.debug",
                "path": "/data/user/0/pkg/databases/columba_database",
                "pool_index": 0,
                "statements": 100,
                "execution_ms": 10,
            },
            {
                "pid": 1002,
                "process_name": "network.columba.app.debug:reticulum",
                "path": "/data/user/0/pkg/databases/columba_database",
                "pool_index": 0,
                "statements": 50,
                "execution_ms": 5,
            },
            {
                "pid": 1002,
                "process_name": "network.columba.app.debug:reticulum",
                "path": "/data/user/0/pkg/databases/interface_database",
                "pool_index": 0,
                "statements": 10,
                "execution_ms": 2,
            },
        ],
        "bridge": {
            "attempts": 0,
            "accepts": 0,
            "callbacks": 0,
            "dropped": 0,
            "outstanding": 0,
        },
    }
    end = {
        "uptime_s": 1060.0,
        "epoch_s": 1060.1,
        "uid": 10123,
        "clk_tck": 100,
        "processes": {
            "app": {
                "pid": 1001,
                "stat_ticks": {"user": 220, "system": 80},
                "io": {
                    "rchar": 4_000_000,
                    "wchar": 2_500_000,
                    "read_bytes": 4000,
                    "write_bytes": 80_000,
                },
            },
            "service": {
                "pid": 1002,
                "stat_ticks": {"user": 350, "system": 90},
                "io": {
                    "rchar": 1_500_000,
                    "wchar": 500_000,
                    "read_bytes": 1500,
                    "write_bytes": 20_000,
                },
            },
        },
        "db_pools": [
            {
                "pid": 1001,
                "process_name": "network.columba.app.debug",
                "path": "/data/user/0/pkg/databases/columba_database",
                "pool_index": 0,
                "statements": 400,
                "execution_ms": 40,
            },
            {
                "pid": 1002,
                "process_name": "network.columba.app.debug:reticulum",
                "path": "/data/user/0/pkg/databases/columba_database",
                "pool_index": 0,
                "statements": 250,
                "execution_ms": 25,
            },
            {
                "pid": 1002,
                "process_name": "network.columba.app.debug:reticulum",
                "path": "/data/user/0/pkg/databases/interface_database",
                "pool_index": 0,
                "statements": 30,
                "execution_ms": 6,
            },
        ],
        "bridge": {
            "attempts": 10,
            "accepts": 10,
            "callbacks": 10,
            "dropped": 0,
            "outstanding": 0,
        },
    }
    counts = _marker_counts(
        incoming_processing=10,
        service_persisted=8,
        replay_skips=2,
        fallback_saves=1,
    )
    return start, end, make_logs(counts, start_epoch=1000.1, end_epoch=1060.1)


class PositiveFixtureTests(unittest.TestCase):
    def setUp(self):
        self.start, self.end, self.logs = make_positive_snapshots()

    def test_known_positive_fixture(self):
        interval = compute_interval(self.start, self.end, self.logs)
        self.assertTrue(interval["valid"], interval["issues"])
        self.assertEqual(interval["status"], "ok")
        self.assertEqual(interval["elapsed_s"], 60.0)
        self.assertAlmostEqual(interval["cpu_s"]["app"], 1.5)
        self.assertAlmostEqual(interval["cpu_s"]["service"], 2.0)
        self.assertAlmostEqual(interval["cpu_s"]["total"], 3.5)
        self.assertAlmostEqual(interval["cpu_s_per_min"]["app"], 1.5)
        self.assertAlmostEqual(interval["cpu_s_per_min"]["service"], 2.0)
        self.assertAlmostEqual(interval["cpu_s_per_min"]["total"], 3.5)
        app_io = interval["io_s"]["app"]
        self.assertEqual(app_io["rchar"], 3_000_000)
        self.assertEqual(app_io["wchar"], 1_500_000)
        self.assertEqual(app_io["read_bytes"], 3000)
        self.assertEqual(app_io["write_bytes"], 78_000)
        self.assertEqual(interval["db_statements"]["app"], 300)
        self.assertEqual(interval["db_statements"]["service"], 220)
        self.assertEqual(interval["db_statements"]["total"], 520)
        self.assertEqual(interval["db_statements_per_min"]["total"], 520.0)
        self.assertEqual(interval["db_execution_ms"]["app"], 30)
        self.assertEqual(interval["db_execution_ms"]["service"], 24)
        self.assertEqual(interval["db_execution_ms"]["total"], 54)
        self.assertEqual(interval["db_execution_ms_per_min"]["total"], 54.0)
        self.assertEqual(interval["log_counts"]["incoming_processing"], 10)
        self.assertEqual(interval["log_counts"]["service_persisted"], 8)
        self.assertEqual(interval["log_counts"]["replay_skips"], 2)
        self.assertEqual(interval["events"]["attempts"], 10)
        self.assertEqual(interval["events"]["backend_callbacks"], 10)
        self.assertEqual(interval["events"]["event_stage"], "python_bridge_callbacks")
        self.assertEqual(interval["rates"]["events_per_s"], 10 / 60)
        self.assertAlmostEqual(interval["rates"]["cpu_per_event_ms_total"], 350.0)
        self.assertTrue(all(interval["validity"].values()), interval["validity"])

    def test_parsers_on_same_fixture_text(self):
        stat = parse_proc_stat("1001 (network.columba.app.debug) S 1 1 1 1 1 1 1 1 1 1 100 50 1 1\n")
        self.assertEqual(stat["pid"], 1001)
        self.assertEqual(stat["utime_ticks"], 100)
        self.assertEqual(stat["stime_ticks"], 50)
        io = parse_proc_io("rchar: 1000000\nwchar: 1000000\nread_bytes: 1000\nwrite_bytes: 2000\n")
        self.assertEqual(io["write_bytes"], 2000)
        dbinfo = parse_dbinfo(
            "** Database info for pid 1001 [network.columba.app.debug] **\n"
            "Connection pool for /data/user/0/pkg/databases/columba_database:\n"
            "  Total execution time (ms): 10\n"
            "  Total statements executed: 100\n"
        )
        self.assertEqual(len(dbinfo), 1)
        self.assertEqual(dbinfo[0]["statements"], 100)
        self.assertEqual(dbinfo[0]["execution_ms"], 10)
        self.assertEqual(dbinfo[0]["pool_index"], 0)
        self.assertEqual(parse_uptime("1000.00 123.00\n"), 1000.0)

    def test_logcat_aggregate_markers(self):
        log = "\n".join(
            [
                "12-21 00:00:01.000 100 MessageCollector D Processing announce: destHash=0123456789abcdef",
                "12-21 00:00:01.100 200 ServicePersistenceManager D Service persisted announce: 0123456789abcdef",
                "12-21 00:00:01.200 200 ServicePersistenceManager D Ignoring replayed announce packet: 0123456789abcdef",
                "12-21 00:00:01.300 100 MessageCollector D Persisted announce to database (fallback): 0123456789abcdef",
                "12-21 00:00:01.400 100 MessageCollector E Failed to persist announce metadata (fallback)",
                "12-21 00:00:01.500 100 MessageCollector E Failed to persist announce to database (fallback)",
                "12-21 00:00:01.600 200 ServicePersistenceManager E Error persisting announce in service: 0123456789abcdef",
                "12-21 00:00:02.000 300 PythonEventBridge I announce dispatch backlog full (4096), 2 announces dropped",
            ]
        )
        counts = parse_logcat_events(log)
        self.assertEqual(counts["incoming_processing"], 1)
        self.assertEqual(counts["service_persisted"], 1)
        self.assertEqual(counts["replay_skips"], 1)
        self.assertEqual(counts["fallback_saves"], 1)
        self.assertEqual(counts["storage_errors"], 3)
        self.assertEqual(counts["python_dropped_cumulative"], 2)

    def test_bounded_epoch_log_window(self):
        text = "\n".join(
            [
                "--------- beginning of main",
                "90.000 100 100 I MessageCollector: Processing announce: destHash=before",
                "105.000 100 100 D MessageCollector: Processing announce: destHash=inside",
                "121.000 100 100 D MessageCollector: Processing announce: destHash=after",
                "not-an-epoch-line PythonEventBridge: announce dispatch backlog full (4096), 3 announces dropped",
            ]
        )
        parsed = parse_epoch_log_window(text, 100.0, 120.0)
        self.assertEqual(parsed["counts"]["incoming_processing"], 1)
        self.assertEqual(parsed["before_window_lines"], 1)
        self.assertEqual(parsed["after_window_lines"], 1)
        self.assertEqual(parsed["malformed_lines"], 1)
        self.assertEqual(parsed["ignored_headers"], 1)
        self.assertEqual(parsed["in_window_lines"], 1)
        self.assertEqual(parsed["first_timestamp_epoch"], 90.0)
        self.assertEqual(parsed["last_timestamp_epoch"], 121.0)
        self.assertNotIn("python_dropped_cumulative", parsed["counts"])
        self.assertIn("python_dropped_cumulative_max_in_window", parsed["counts"])

    def test_oldest_retained_probe(self):
        self.assertIsNone(parse_epoch_oldest_retained(""))
        self.assertEqual(
            parse_epoch_oldest_retained(
                "--------- beginning of main\n95.500 100 100 I Probe: oldest\n"
            ),
            95.5,
        )

    def test_processing_log_is_app_receipt_not_backend_callback(self):
        start = copy.deepcopy(self.start)
        end = copy.deepcopy(self.end)
        start["bridge"] = None
        end["bridge"] = None
        interval = compute_interval(start, end, self.logs)
        self.assertIsNone(interval["events"]["backend_callbacks"])
        self.assertEqual(interval["events"]["app_processing_receipts"], 10)
        self.assertEqual(interval["events"]["event_stage"], "app_message_collector_receipts")
        self.assertEqual(interval["rates"]["events"], 10)
        self.assertTrue(interval["valid"], interval["issues"])

    def test_log_coverage_gap_invalidates_events_only(self):
        start = copy.deepcopy(self.start)
        end = copy.deepcopy(self.end)
        start["bridge"] = None
        end["bridge"] = None
        logs = make_logs(
            _marker_counts(incoming_processing=10),
            covered=False,
            earliest_retained=1020.0,
            start_epoch=1000.1,
            end_epoch=1060.1,
        )
        interval = compute_interval(start, end, logs)
        self.assertFalse(interval["valid"])
        self.assertEqual(interval["status"], "partial")
        self.assertFalse(interval["validity"]["events"])
        self.assertTrue(interval["validity"]["cpu"])
        self.assertTrue(interval["validity"]["sql_statements"])
        self.assertTrue(interval["validity"]["io_logical"])
        self.assertFalse(interval["log_valid"])
        self.assertFalse(interval["log_coverage"]["covered"])
        self.assertEqual(interval["events"]["app_processing_receipts"], None)
        self.assertIn("logs:log_buffer_precedes_window_start", interval["issues"])
        self.assertAlmostEqual(interval["cpu_s"]["total"], 3.5)
        self.assertNotIn("events", interval["rates"])

    def test_missing_sql_execution_invalidates_only_that_metric(self):
        start = copy.deepcopy(self.start)
        end = copy.deepcopy(self.end)
        end["db_pools"][1]["execution_ms"] = None
        interval = compute_interval(start, end, self.logs)
        self.assertFalse(interval["valid"])
        self.assertEqual(interval["status"], "partial")
        self.assertTrue(interval["validity"]["cpu"])
        self.assertTrue(interval["validity"]["sql_statements"])
        self.assertFalse(interval["validity"]["sql_execution_ms"])
        self.assertEqual(interval["db_statements"]["total"], 520)
        self.assertIsNone(interval["db_execution_ms"]["service"])
        self.assertIsNone(interval["db_execution_ms"]["total"])
        self.assertTrue(
            any(issue.startswith("service:missing_execution_ms") for issue in interval["issues"])
        )

    def test_real_android_dbinfo_fixture_retains_all_pools(self):
        fixture = "\n".join(
            [
                "** Database info for pid 1001 [network.columba.app.debug] **",
                "Connection pool for /data/user/0/pkg/databases/columba_database:",
                "  Total execution time (ms): 0",
                "  Total statements executed: 0",
                "Connection pool for /data/user/0/pkg/databases/columba_database:",
                "  Total execution time (ms): 299",
                "  Total statements executed: 538",
                "** Database info for pid 1002 [network.columba.app.debug:reticulum] **",
                "Connection pool for /data/user/0/pkg/databases/columba_database:",
                "  Total execution time (ms): 0",
                "  Total statements executed: 0",
                "Connection pool for /data/user/0/pkg/databases/columba_database:",
                "  Total execution time (ms): 140",
                "  Total statements executed: 666",
                "Connection pool for /data/user/0/pkg/databases/interface_database:",
                "  Total execution time (ms): 0",
                "  Total statements executed: 0",
                "Connection pool for /data/user/0/pkg/databases/interface_database:",
                "  Total execution time (ms): 0",
                "  Total statements executed: 0",
            ]
        )
        pools = parse_dbinfo(fixture)
        self.assertEqual(len(pools), 6)
        self.assertEqual(
            [(pool["pid"], pool["pool_index"]) for pool in pools],
            [(1001, 0), (1001, 1), (1002, 0), (1002, 1), (1002, 0), (1002, 1)],
        )
        # The final pool of the first process survives the next process header.
        self.assertEqual(pools[1]["statements"], 538)
        self.assertEqual(pools[1]["execution_ms"], 299)
        self.assertEqual(pools[3]["statements"], 666)
        self.assertEqual(pools[3]["execution_ms"], 140)

        start_pools = [
            {
                "pid": pool["pid"],
                "process_name": pool["process_name"],
                "path": pool["path"],
                "pool_index": pool["pool_index"],
                "statements": 0,
                "execution_ms": 0,
            }
            for pool in pools
        ]
        end_pools = copy.deepcopy(pools)
        start, end, logs = make_positive_snapshots()
        start["db_pools"] = start_pools
        end["db_pools"] = end_pools
        interval = compute_interval(start, end, logs)
        self.assertTrue(interval["valid"], interval["issues"])
        self.assertEqual(interval["db_statements"]["app"], 538)
        self.assertEqual(interval["db_statements"]["service"], 666)
        self.assertEqual(interval["db_statements"]["total"], 1204)
        self.assertEqual(interval["db_execution_ms"]["app"], 299)
        self.assertEqual(interval["db_execution_ms"]["service"], 140)
        self.assertEqual(interval["db_execution_ms"]["total"], 439)
        self.assertEqual(interval["processes"]["app"]["db_pool_count_start"], 2)
        self.assertEqual(interval["processes"]["app"]["db_pool_count_end"], 2)
        self.assertEqual(interval["processes"]["service"]["db_pool_count_end"], 4)
        app_rows = interval["db_statements_by_pool"]["app"]
        self.assertEqual([row["pool_index"] for row in app_rows], [0, 1])
        self.assertEqual(app_rows[1]["statements_delta"], 538)
        self.assertEqual(app_rows[1]["execution_ms_delta"], 299)


class InvalidIntervalTests(unittest.TestCase):
    def _base(self, uptime, pid_app=1001, pid_service=1002):
        return {
            "uptime_s": uptime,
            "clk_tck": 100,
            "processes": {
                "app": {
                    "pid": pid_app,
                    "stat_ticks": {"user": 100, "system": 10},
                    "io": {"rchar": 1000, "wchar": 100, "read_bytes": 10, "write_bytes": 20},
                },
                "service": {
                    "pid": pid_service,
                    "stat_ticks": {"user": 200, "system": 20},
                    "io": {"rchar": 2000, "wchar": 200, "read_bytes": 20, "write_bytes": 40},
                },
            },
            "db_pools": [
                {
                    "pid": pid_app,
                    "path": "/db/columba_database",
                    "statements": 10,
                    "execution_ms": 1,
                },
                {
                    "pid": pid_service,
                    "path": "/db/columba_database",
                    "statements": 20,
                    "execution_ms": 2,
                },
            ],
        }

    def test_pid_reset(self):
        start = self._base(1000.0, pid_app=1001)
        end = self._base(1100.0, pid_app=1002)
        end["processes"]["app"]["stat_ticks"] = {"user": 150, "system": 20}
        end["processes"]["service"]["stat_ticks"] = {"user": 300, "system": 40}
        interval = compute_interval(start, end)
        self.assertFalse(interval["valid"])
        self.assertEqual(interval["status"], "pid_reset")
        self.assertIsNone(interval["cpu_s"]["app"])
        self.assertIsNone(interval["db_statements"]["app"])
        self.assertIsNone(interval["cpu_s"]["total"])
        self.assertIsNone(interval["cpu_s_per_min"]["total"])
        self.assertAlmostEqual(interval["cpu_s"]["service"], 1.2)
        self.assertFalse(
            any(
                value is not None and value < 0
                for value in (interval["cpu_s"]["app"], interval["cpu_s"]["service"])
            )
        )

    def test_empty_interval(self):
        start = self._base(2000.0)
        end = self._base(2000.0)
        interval = compute_interval(start, end)
        self.assertFalse(interval["valid"])
        self.assertEqual(interval["status"], "empty_interval")
        self.assertEqual(interval["elapsed_s"], 0.0)
        self.assertIsNone(interval["cpu_s"]["total"])
        self.assertIsNone(interval["cpu_s_per_min"]["total"])
        self.assertFalse(interval["rates"])

    def test_dropped_events_and_losses(self):
        start = self._base(3000.0)
        start["bridge"] = {
            "attempts": 0,
            "accepts": 0,
            "callbacks": 0,
            "dropped": 0,
            "outstanding": 0,
        }
        end = self._base(3060.0)
        end["processes"]["app"]["stat_ticks"] = {"user": 160, "system": 20}
        end["processes"]["service"]["stat_ticks"] = {"user": 280, "system": 40}
        end["bridge"] = {
            "attempts": 20,
            "accepts": 18,
            "callbacks": 17,
            "dropped": 2,
            "outstanding": 0,
        }
        interval = compute_interval(start, end)
        self.assertTrue(interval["valid"], interval["issues"])
        events = interval["events"]
        self.assertEqual(events["attempts"], 20)
        self.assertEqual(events["queue_accepts"], 18)
        self.assertEqual(events["python_drops"], 2)
        self.assertEqual(events["backend_callbacks"], 17)
        self.assertEqual(events["queue_losses"], 1)
        self.assertEqual(events["event_losses"], 3)
        self.assertEqual(interval["rates"]["events"], 17)

    def test_counter_reset_not_negative(self):
        start = self._base(4000.0)
        end = self._base(4060.0)
        end["processes"]["app"]["stat_ticks"] = {"user": 50, "system": 10}
        interval = compute_interval(start, end)
        self.assertFalse(interval["valid"])
        self.assertEqual(interval["status"], "counter_reset")
        self.assertFalse(interval["validity"]["cpu"])
        self.assertIsNone(interval["cpu_s"]["app"])
        self.assertIsNone(interval["cpu_s"]["total"])
        self.assertFalse(
            any(
                value is not None and value < 0 for value in interval["cpu_s"].values()
            )
        )

    def test_new_unpaired_pool_invalidates_sql(self):
        start = self._base(5000.0)
        end = self._base(5060.0)
        end["db_pools"].append(
            {
                "pid": 1002,
                "path": "/db/interface_database",
                "statements": 30,
                "execution_ms": 3,
            }
        )
        interval = compute_interval(start, end)
        self.assertFalse(interval["valid"])
        self.assertFalse(interval["validity"]["sql_statements"])
        self.assertFalse(interval["validity"]["sql_execution_ms"])
        self.assertIsNone(interval["db_statements"]["service"])
        self.assertIsNone(interval["db_execution_ms"]["total"])
        self.assertIn(
            "service:new_pool_unpaired:interface_database#0", interval["issues"]
        )
        self.assertFalse(any("/db/" in issue for issue in interval["issues"]))

    def test_latency_summary(self):
        values = [s * 1_000_000 for s in (1, 2, 3, 4, 100)]
        summary = summarize_ns(values)
        self.assertEqual(summary["count"], 5)
        self.assertEqual(summary["p50_ms"], 3.0)
        self.assertEqual(summary["p95_ms"], 100.0)
        self.assertEqual(summary["p99_ms"], 100.0)
        self.assertEqual(summarize_ns([])["p99_ms"], None)


class Plan18LogShapeTests(unittest.TestCase):
    def test_count_log_severities_groups_by_severity_category_and_bytes(self):
        lines = [
            "1000.100 200 201 I MessageCollector: Processing announce: destHash=abcd",
            "1000.110 200 201 D ServicePersistenceManager: Service persisted announce: abcd",
            "1000.200 200 202 W libc    : short tag warning body",
            "1000.300 300 301 E audit   : avc: denied { read } for pid=1",
            "1000.400 300 302 V OtherTag: verbose body",
            "not an epoch line",
        ]
        shape = count_log_severities("\n".join(lines))
        self.assertEqual(shape["lines"], 5)
        self.assertEqual(shape["by_severity"],
                         {"V": 1, "D": 1, "I": 1, "W": 1, "E": 1, "F": 0})
        expected_bytes = sum(len(line.encode("utf-8")) for line in lines[:5])
        self.assertEqual(shape["bytes"], expected_bytes)
        self.assertEqual(shape["bytes_by_severity"]["I"],
                         len(lines[0].encode("utf-8")))
        self.assertEqual(shape["bytes_by_severity"]["D"],
                         len(lines[1].encode("utf-8")))
        # "libc    :" padded tag still parses and lands in other (not columba).
        # Real app tags MessageCollector and ServicePersistenceManager count as columba.
        self.assertEqual(shape["by_category"],
                         {"columba": 2, "selinux_audit": 1, "other": 2})
        columba_bytes = len(lines[0].encode("utf-8")) + len(lines[1].encode("utf-8"))
        self.assertEqual(shape["bytes_by_category"]["columba"], columba_bytes)

    def test_epoch_window_distinct_destinations_and_reconnect_marker(self):
        text = "\n".join([
            "1000.0 1 1 I MessageCollector: Processing announce: destHash=aa",
            "1001.0 1 1 I MessageCollector: Processing announce: destHash=bb",
            "1002.0 1 1 W MessageCollector: Processing announce: destHash=aa",
            "1003.0 1 1 I MessageCollector: attempting to reconnect",
            "1200.0 1 1 I MessageCollector: Processing announce: destHash=cc",
        ])
        parsed = parse_epoch_log_window(text, 1000.0, 1100.0)
        self.assertEqual(parsed["counts"]["incoming_processing"], 3)
        self.assertEqual(parsed["counts"]["distinct_announce_destinations"], 2)
        self.assertEqual(parsed["counts"]["reconnect_attempts"], 1)
        self.assertEqual(parsed["in_window_lines"], 4)
        self.assertEqual(len(parsed["window_lines"]), 4)


if __name__ == "__main__":
    unittest.main()
