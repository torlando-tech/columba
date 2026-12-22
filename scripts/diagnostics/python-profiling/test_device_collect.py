import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import device_collect as dc
from cpu_metrics import compute_interval

BASE_EPOCH = 1_760_000_000.0


class FakeAdb:
    """Fake adb shell for device collector snapshot, log and metadata tests."""

    def __init__(self, package):
        self.package = package
        self.serial = None
        self.uptime = 1000.0
        self.clk_tck = 100
        self.uid = 10123
        self.pids = {"app": 1001, "service": 1002}
        self.ticks = {"app": (100, 50), "service": (200, 40)}
        self.io = {
            "app": {"rchar": 1_000_000, "wchar": 1_000_000, "read_bytes": 1000, "write_bytes": 2000},
            "service": {"rchar": 500_000, "wchar": 250_000, "read_bytes": 500, "write_bytes": 1000},
        }
        self.db = {
            ("app", 0): {"path": "/data/user/0/pkg/databases/columba_database", "statements": 0, "execution_ms": 0},
            ("app", 1): {"path": "/data/user/0/pkg/databases/columba_database", "statements": 100, "execution_ms": 10},
            ("service", 0): {"path": "/data/user/0/pkg/databases/columba_database", "statements": 0, "execution_ms": 0},
            ("service", 1): {"path": "/data/user/0/pkg/databases/columba_database", "statements": 50, "execution_ms": 5},
            ("service_iface", 0): {"path": "/data/user/0/pkg/databases/interface_database", "statements": 0, "execution_ms": 0},
            ("service_iface", 1): {"path": "/data/user/0/pkg/databases/interface_database", "statements": 10, "execution_ms": 2},
        }
        self.logcat = ""
        self.log_oldest_epoch = BASE_EPOCH + 900.0
        self.commands = []

    def shell(self, command, timeout=60.0):
        self.commands.append(command)
        if command == "cat /proc/uptime":
            before = self.uptime
            self.uptime += 0.1
            return f"{before:.2f} 9.99\n"
        raise dc.DeviceError(f"unexpected shell command: {command}")

    def _dbinfo(self):
        def block(pid, name, pools):
            lines = [f"** Database info for pid {pid} [{name}] **"]
            for key, pool_index in pools:
                pool = self.db[(key, pool_index)]
                lines.extend(
                    [
                        f"Connection pool for {pool['path']}:",
                        f"  Total execution time (ms): {pool['execution_ms']}",
                        f"  Total statements executed: {pool['statements']}",
                    ]
                )
            return lines

        lines = []
        lines.extend(block(self.pids["app"], self.package, [("app", 0), ("app", 1)]))
        lines.extend(
            block(
                self.pids["service"],
                self.package + ":reticulum",
                [("service", 0), ("service", 1), ("service_iface", 0), ("service_iface", 1)],
            )
        )
        lines.extend(
            [
                "** Database info for pid 9999 [com.example.other] **",
                "Connection pool for /data/user/0/com.example.other/databases/other.db:",
                "  Total execution time (ms): 111",
                "  Total statements executed: 999",
            ]
        )
        return "\n".join(lines) + "\n"

    def allow(self, command, run_as=False, timeout=60.0):
        self.commands.append(command)
        if command in ("date +%s.%N", "date +%s"):
            return f"{BASE_EPOCH + self.uptime:.6f}\n"
        if command == "getconf CLK_TCK":
            return f"{self.clk_tck}\n"
        if command == "id -u":
            return f"{self.uid}\n"
        if command == f"pidof {self.package}":
            return f"{self.pids['app']}\n"
        if command == f"pidof {self.package}:reticulum":
            return f"{self.pids['service']}\n"
        for role, pid in self.pids.items():
            if command == f"cat /proc/{pid}/stat":
                user, system = self.ticks[role]
                return f"{pid} ({role}) S 1 1 1 1 1 1 1 1 1 1 {user} {system} 1 1\n"
            if command == f"cat /proc/{pid}/io":
                io = self.io[role]
                return "".join(f"{key}: {value}\n" for key, value in io.items())
        if command.startswith("dumpsys dbinfo"):
            return next("** Database info for pid " + part for part in self._dbinfo().split("** Database info for pid ") if part.startswith(command.split()[-1] + " "))
        if command.startswith("logcat -d -v epoch --uid="):
            return f"{self.log_oldest_epoch:.6f} 100 100 I ProbeTag: oldest\n"
        if command.startswith("logcat -v epoch --uid="):
            return self.logcat
        if command.startswith("dumpsys package "):
            return (
                "versionCode=20414046\n"
                "versionName=2.4.14.0034-dev-debug\n"
                f"codePath=/data/app/~~abc/{self.package}-xyz\n"
                "DEBUGGABLE\n"
                "firstInstallTime=2026-12-19 15:00:00\n"
                "lastUpdateTime=2026-12-20 11:30:00\n"
            )
        if command.startswith("pm path "):
            return f"package:/data/app/~~abc/{self.package}-xyz/base.apk\n"
        if command.startswith("sha256sum "):
            return f"{'a' * 64}  /data/app/~~abc/{self.package}-xyz/base.apk\n"
        return None


class DeviceCollectorTests(unittest.TestCase):
    def _bounded_logcat(self, count=10, start_offset_s=10.0):
        lines = []
        for index in range(count):
            epoch = BASE_EPOCH + 1000.0 + start_offset_s + index * 0.1
            lines.append(
                f"{epoch:.3f} 1001 1001 D MessageCollector: "
                "Processing announce: destHash=0123456789abcdef"
            )
        return "\n".join(lines) + "\n"

    def test_snapshot_and_interval_with_fake_adb(self):
        fake = FakeAdb("network.columba.app.debug")
        start = dc.collect_snapshot(fake)

        fake.ticks = {"app": (220, 80), "service": (350, 90)}
        fake.io = {
            "app": {"rchar": 4_000_000, "wchar": 2_500_000, "read_bytes": 4000, "write_bytes": 80_000},
            "service": {"rchar": 1_500_000, "wchar": 500_000, "read_bytes": 1500, "write_bytes": 20_000},
        }
        fake.db[("app", 1)] = {"path": "/data/user/0/pkg/databases/columba_database", "statements": 400, "execution_ms": 40}
        fake.db[("service", 1)] = {"path": "/data/user/0/pkg/databases/columba_database", "statements": 250, "execution_ms": 25}
        fake.db[("service_iface", 1)] = {"path": "/data/user/0/pkg/databases/interface_database", "statements": 30, "execution_ms": 6}
        fake.logcat = self._bounded_logcat()
        fake.uptime = 1060.0
        end = dc.collect_snapshot(fake)
        logs = dc.collect_log_window(fake, start["uid"], start["epoch_s"], end["epoch_s"])
        interval = compute_interval(start, end, logs)

        self.assertTrue(interval["valid"], interval["issues"])
        self.assertTrue(all(interval["validity"].values()), interval["validity"])
        self.assertEqual(interval["elapsed_s"], 60.0)
        self.assertAlmostEqual(interval["cpu_s"]["app"], 1.5)
        self.assertAlmostEqual(interval["cpu_s"]["service"], 2.0)
        self.assertAlmostEqual(interval["cpu_s"]["total"], 3.5)
        self.assertEqual(interval["io_s"]["app"]["write_bytes"], 78_000)
        self.assertEqual(interval["db_statements"]["app"], 300)
        self.assertEqual(interval["db_statements"]["service"], 220)
        self.assertEqual(interval["db_statements"]["total"], 520)
        self.assertEqual(interval["db_execution_ms"]["app"], 30)
        self.assertEqual(interval["db_execution_ms"]["service"], 24)
        self.assertEqual(interval["db_execution_ms"]["total"], 54)
        self.assertEqual(interval["events"]["app_processing_receipts"], 10)
        self.assertIsNone(interval["events"]["backend_callbacks"])
        self.assertEqual(interval["events"]["event_stage"], "app_message_collector_receipts")
        self.assertEqual(interval["rates"]["events"], 10)
        self.assertAlmostEqual(interval["rates"]["cpu_per_event_ms_total"], 350.0)
        self.assertTrue(interval["log_coverage"]["covered"])
        self.assertEqual(interval["log_coverage"]["uid"], 10123)
        self.assertEqual(interval["log_coverage"]["earliest_retained_epoch"], BASE_EPOCH + 900.0)
        self.assertEqual(start["clk_tck"], 100)
        self.assertAlmostEqual(start["snapshot_skew_s"], 0.1)
        self.assertEqual(start["db_pool_count"], 6)
        self.assertEqual(start["db_collection_filter"], "pid_scoped")
        self.assertFalse(any(pool.get("pid") == 9999 for pool in start["db_pools"]))
        self.assertEqual(
            [pool["pool_index"] for pool in start["db_pools"] if pool["pid"] == 1002],
            [0, 1, 0, 1],
        )

        self.assertEqual(set(cmd for cmd in fake.commands if cmd.startswith("dumpsys dbinfo")),
                         {"dumpsys dbinfo 1001", "dumpsys dbinfo 1002"})
        probe_commands = [
            command for command in fake.commands if command.startswith("logcat -d -v epoch")
        ]
        bounded_commands = [
            command for command in fake.commands
            if command.startswith("logcat -v epoch")
        ]
        self.assertTrue(probe_commands)
        self.assertIn("--uid=10123", probe_commands[0])
        self.assertIn("-m 1", probe_commands[0])
        self.assertNotIn(" -t ", probe_commands[0])
        self.assertTrue(bounded_commands)
        self.assertIn("--uid=10123", bounded_commands[0])
        self.assertIn("-t ", bounded_commands[0])
        self.assertNotIn("logcat -d -v brief", fake.commands)

    def test_missing_log_coverage_invalidates_events_not_cpu(self):
        fake = FakeAdb("network.columba.app.debug")
        start = dc.collect_snapshot(fake)
        fake.uptime = 1060.0
        end = dc.collect_snapshot(fake)
        fake.log_oldest_epoch = BASE_EPOCH + 1020.0
        logs = dc.collect_log_window(fake, start["uid"], start["epoch_s"], end["epoch_s"])
        interval = compute_interval(start, end, logs)
        self.assertFalse(logs["coverage"]["covered"])
        self.assertIn("log_buffer_precedes_window_start", logs["coverage"]["issues"])
        self.assertFalse(interval["valid"])
        self.assertEqual(interval["status"], "partial")
        self.assertFalse(interval["validity"]["events"])
        self.assertTrue(interval["validity"]["cpu"])
        self.assertTrue(interval["validity"]["sql_statements"])
        self.assertTrue(interval["validity"]["sql_execution_ms"])
        self.assertTrue(interval["validity"]["io_logical"])
        self.assertFalse(interval["log_valid"])
        self.assertIsNone(interval["events"]["app_processing_receipts"])
        self.assertIn("logs:log_buffer_precedes_window_start", interval["issues"])
        self.assertEqual(interval["cpu_s"]["total"], 0.0)

    def test_pid_fallback_listing(self):
        app, service = dc._match_pid_listing(
            "PID NAME\n1001 network.columba.app.debug\n1002 network.columba.app.debug:reticulum\n",
            "network.columba.app.debug",
        )
        self.assertEqual((app, service), (1001, 1002))

    def test_metadata_parsers(self):
        types = dc.parse_interface_types(
            "[interface]\ntype = TCPClientInterface\ndestination = 10.0.0.1:47555\n"
            "[interface]\ntype = AutoInterface\n"
        )
        self.assertEqual(types, ["TCPClientInterface", "AutoInterface"])
        self.assertEqual(
            dc.parse_ls_size("-rw-rw---- 1 10123 10123 209960 2026-12-20 12:00 columba_database\n"),
            209960,
        )
        self.assertIsNone(dc.parse_ls_size("ls: columba_database: No such file"))

    def test_metadata_installed_apk_provenance(self):
        fake = FakeAdb("network.columba.app.debug")
        meta = dc.collect_metadata(fake)
        provenance = meta["installed_apk_provenance"]
        self.assertEqual(
            provenance["paths"], ["/data/app/~~abc/network.columba.app.debug-xyz/base.apk"]
        )
        self.assertEqual(provenance["sha256"], ["a" * 64])
        self.assertTrue(provenance["code_path_matches_pm_path"])
        self.assertEqual(provenance["last_update_time"], "2026-12-20 11:30:00")
        self.assertIn("not evidence of installed APK provenance", provenance["note"])
        self.assertEqual(meta["package"]["version_code"], 20414046)

    def test_aggregate_labels_insufficient_runs(self):
        fake = FakeAdb("network.columba.app.debug")
        start = dc.collect_snapshot(fake)
        fake.uptime = 1060.0
        end = dc.collect_snapshot(fake)
        logs = dc.collect_log_window(fake, start["uid"], start["epoch_s"], end["epoch_s"])
        interval = compute_interval(start, end, logs)
        interval["snapshot_skew_s"] = 0.0
        run = {
            "arm": "quiet",
            "repeat": 1,
            "start": start,
            "end": end,
            "logs": logs,
            "interval": interval,
        }
        aggregate = dc.aggregate_runs([run])
        self.assertEqual(aggregate["repeat_count"], 1)
        self.assertTrue(aggregate["insufficient_runs"])
        self.assertTrue(aggregate["insufficient_runs_by_metric"]["cpu"])
        self.assertEqual(aggregate["metric_valid_counts"]["cpu"], 1)
        self.assertIsNotNone(aggregate["median_range"]["cpu_s_per_min_total"]["median"])
        self.assertIsNotNone(
            aggregate["median_range"]["db_execution_ms_per_min_total"]["median"]
        )
        self.assertEqual(aggregate["log_covered_run_count"], 1)


if __name__ == "__main__":
    unittest.main()
