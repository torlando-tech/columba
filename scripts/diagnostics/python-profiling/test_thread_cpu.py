import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from thread_cpu import compute_thread_attribution, parse_thread_stats


def _thread(tid, name, ticks, state="S"):
    return {"tid": tid, "name": name, "state": state, "ticks": ticks}


def _snapshot(uptime, *, service_process_ticks, service_threads, service_thread_issues=None):
    return {
        "uptime_s": uptime,
        "epoch_s": 1000.0 + uptime,
        "clk_tck": 100,
        "roles": {
            "app": {
                "pid": 1001,
                "process_ticks": {"ticks": 0},
                "threads": {1001: _thread(1001, "app-main", 0)},
                "thread_issues": [],
            },
            "service": {
                "pid": 2002,
                "process_ticks": (
                    {"ticks": service_process_ticks}
                    if service_process_ticks is not None
                    else None
                ),
                "threads": service_threads,
                "thread_issues": service_thread_issues or [],
            },
        },
    }


class ThreadAttributionTests(unittest.TestCase):
    def test_paired_thread_delta_and_process_coverage(self):
        start = _snapshot(
            100.0,
            service_process_ticks=20,
            service_threads={
                2002: _thread(2002, "service-main", 15),
                2003: _thread(2003, "python-worker", 5),
            },
        )
        end = _snapshot(
            160.0,
            service_process_ticks=95,
            service_threads={
                2002: _thread(2002, "service-main", 80),
                2003: _thread(2003, "python-worker", 15),
            },
        )
        result = compute_thread_attribution(start, end)
        self.assertTrue(result["valid"], result["issues"])
        self.assertEqual(result["elapsed_s"], 60.0)
        service = result["roles"]["service"]
        self.assertTrue(service["process_cpu_valid"])
        self.assertTrue(service["thread_coverage_valid"])
        self.assertEqual(service["process_ticks_delta"], 75)
        self.assertAlmostEqual(service["process_cpu_s"], 0.75)
        self.assertEqual(service["thread_complete_ticks"], 75)
        self.assertAlmostEqual(service["thread_complete_cpu_s"], 0.75)
        self.assertEqual(service["unattributed_ticks"], 0)
        self.assertEqual(service["complete_thread_count"], 2)
        rows = {row["tid"]: row for row in service["threads"]}
        self.assertEqual(rows[2002]["ticks"], 65)
        self.assertEqual(rows[2002]["coverage"], "paired")
        self.assertTrue(rows[2002]["in_complete_thread_sum"])
        self.assertEqual(rows[2003]["ticks"], 10)
        self.assertAlmostEqual(rows[2002]["cpu_s"], 0.65)
        # Thread totals are reported separately, never folded into process CPU.
        self.assertEqual(service["process_cpu_s"], service["thread_complete_cpu_s"])

    def test_created_thread_persisting_is_complete(self):
        start = _snapshot(
            200.0,
            service_process_ticks=10,
            service_threads={2002: _thread(2002, "service-main", 10)},
        )
        end = _snapshot(
            260.0,
            service_process_ticks=42,
            service_threads={
                2002: _thread(2002, "service-main", 30),
                2004: _thread(2004, "new-worker", 12),
            },
        )
        result = compute_thread_attribution(start, end)
        self.assertTrue(result["valid"], result["issues"])
        service = result["roles"]["service"]
        rows = {row["tid"]: row for row in service["threads"]}
        self.assertEqual(rows[2002]["ticks"], 20)
        self.assertEqual(rows[2004]["ticks"], 12)
        self.assertEqual(rows[2004]["coverage"], "created_after_start")
        self.assertTrue(rows[2004]["in_complete_thread_sum"])
        self.assertEqual(service["thread_complete_ticks"], 32)
        self.assertEqual(service["unattributed_ticks"], 0)

    def test_exited_thread_is_partial_and_missing_coverage(self):
        start = _snapshot(
            300.0,
            service_process_ticks=15,
            service_threads={
                2002: _thread(2002, "service-main", 10),
                2003: _thread(2003, "short-worker", 5),
            },
        )
        sample = _snapshot(
            330.0,
            service_process_ticks=None,
            service_threads={
                2002: _thread(2002, "service-main", 16),
                2003: _thread(2003, "short-worker", 8),
            },
        )
        end = _snapshot(
            360.0,
            service_process_ticks=30,
            service_threads={2002: _thread(2002, "service-main", 22)},
        )
        result = compute_thread_attribution(start, end, [sample])
        self.assertFalse(result["valid"])
        service = result["roles"]["service"]
        self.assertTrue(service["process_cpu_valid"])
        self.assertFalse(service["thread_coverage_valid"])
        self.assertEqual(service["process_ticks_delta"], 15)
        self.assertEqual(service["thread_complete_ticks"], 12)
        self.assertEqual(service["thread_partial_observed_ticks"], 3)
        rows = {row["tid"]: row for row in service["threads"]}
        self.assertEqual(rows[2003]["coverage"], "exited_before_end")
        self.assertFalse(rows[2003]["in_complete_thread_sum"])
        self.assertEqual(rows[2003]["ticks"], 3)
        self.assertIn(
            "thread_exited_before_end:2003",
            service["missing_coverage_issues"],
        )

    def test_created_and_exited_between_samples_is_missing_coverage(self):
        start = _snapshot(
            400.0,
            service_process_ticks=10,
            service_threads={2002: _thread(2002, "service-main", 10)},
        )
        sample = _snapshot(
            430.0,
            service_process_ticks=None,
            service_threads={
                2002: _thread(2002, "service-main", 15),
                2005: _thread(2005, "ephemeral-worker", 5),
            },
        )
        end = _snapshot(
            460.0,
            service_process_ticks=25,
            service_threads={2002: _thread(2002, "service-main", 20)},
        )
        result = compute_thread_attribution(start, end, [sample])
        self.assertFalse(result["valid"])
        service = result["roles"]["service"]
        self.assertEqual(service["thread_complete_ticks"], 10)
        self.assertEqual(service["thread_partial_observed_ticks"], 5)
        rows = {row["tid"]: row for row in service["threads"]}
        self.assertEqual(rows[2005]["coverage"], "created_and_exited")
        self.assertFalse(rows[2005]["in_complete_thread_sum"])
        self.assertEqual(rows[2005]["ticks"], 5)
        self.assertIn(
            "thread_created_and_exited:2005",
            service["missing_coverage_issues"],
        )

    def test_missing_boundary_thread_table_invalidates_thread_coverage(self):
        start = _snapshot(
            500.0,
            service_process_ticks=10,
            service_threads={2002: _thread(2002, "service-main", 10)},
        )
        end = _snapshot(
            560.0,
            service_process_ticks=30,
            service_threads=None,
            service_thread_issues=["thread_stat_read_failed"],
        )
        result = compute_thread_attribution(start, end)
        self.assertFalse(result["valid"])
        service = result["roles"]["service"]
        self.assertTrue(service["process_cpu_valid"])
        self.assertFalse(service["thread_coverage_valid"])
        self.assertEqual(service["process_ticks_delta"], 20)
        self.assertTrue(
            any("missing_thread_table" in issue for issue in service["missing_coverage_issues"]),
            service["missing_coverage_issues"],
        )
        self.assertEqual(service["threads"][0]["coverage"], "missing_boundary_thread_table")
        self.assertIsNone(service["threads"][0]["ticks"])

    def test_process_thread_mismatch_invalidates_coverage(self):
        start = _snapshot(
            600.0,
            service_process_ticks=10,
            service_threads={2002: _thread(2002, "service-main", 10)},
        )
        end = _snapshot(
            660.0,
            service_process_ticks=80,
            service_threads={2002: _thread(2002, "service-main", 30)},
        )
        result = compute_thread_attribution(start, end)
        self.assertFalse(result["valid"])
        service = result["roles"]["service"]
        self.assertEqual(service["unattributed_ticks"], 50)
        self.assertTrue(
            any("process_thread_mismatch" in issue for issue in service["issues"]),
            service["issues"],
        )

    def test_pid_change_and_process_counter_reset(self):
        start = _snapshot(
            700.0,
            service_process_ticks=10,
            service_threads={2002: _thread(2002, "service-main", 10)},
        )
        changed = _snapshot(
            760.0,
            service_process_ticks=20,
            service_threads={2003: _thread(2003, "service-main", 20)},
        )
        changed["roles"]["service"]["pid"] = 2003
        result = compute_thread_attribution(start, changed)
        self.assertFalse(result["valid"])
        self.assertEqual(result["roles"]["service"]["status"], "pid_reset")

        reset_start = _snapshot(
            800.0,
            service_process_ticks=50,
            service_threads={2002: _thread(2002, "service-main", 50)},
        )
        reset_end = _snapshot(
            860.0,
            service_process_ticks=10,
            service_threads={2002: _thread(2002, "service-main", 10)},
        )
        reset_result = compute_thread_attribution(reset_start, reset_end)
        self.assertFalse(reset_result["valid"])
        reset_service = reset_result["roles"]["service"]
        self.assertEqual(reset_service["status"], "counter_reset")
        self.assertIsNone(reset_service["process_cpu_s"])

    def test_parse_thread_stats_with_spaced_comm(self):
        text = "\n".join(
            [
                "2002 (service main) S 1 1 1 1 1 1 1 1 1 1 10 5 0 0",
                "2003 (python-worker) R 2002 1 1 1 1 1 1 1 1 1 3 2 0 0",
                "not a proc stat line",
            ]
        )
        parsed = parse_thread_stats(text)
        self.assertEqual(parsed["malformed_lines"], 1)
        self.assertEqual(parsed["threads"][2002]["name"], "service main")
        self.assertEqual(parsed["threads"][2002]["ticks"], 15)
        self.assertEqual(parsed["threads"][2003]["state"], "R")
        self.assertEqual(parsed["threads"][2003]["ticks"], 5)


if __name__ == "__main__":
    unittest.main()
