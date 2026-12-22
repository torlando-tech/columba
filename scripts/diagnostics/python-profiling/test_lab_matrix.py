import unittest
from unittest.mock import Mock
import device_collect as dc
import lab_matrix as lab
import thread_cpu as tc


class LabTests(unittest.TestCase):
    def test_matching_load_inside_window(self):
        steady, burst = [lab.schedule(arm, 120, None) for arm in ("steady", "bursty")]
        self.assertEqual(144, len(steady))
        self.assertEqual([e["peer_index"] for e in steady], [e["peer_index"] for e in burst])
        for event in steady + burst:
            self.assertTrue(2 <= event["offset_s"] <= 116)
        self.assertEqual([], lab.schedule("quiet", 120, None))

    def test_reject_secondary_user_or_wrong_uid(self):
        adb = Mock(package=lab.PACKAGE)
        adb.shell.return_value = "10"
        with self.assertRaises(dc.DeviceError):
            dc.check_target(adb)
        adb.shell.return_value = "0"
        adb.allow.side_effect = ["10123", "500", "600", "10123", "10124"]
        with self.assertRaises(dc.DeviceError):
            dc.check_target(adb)

    def test_skew_and_drift_exclude_even_individually_valid_counters(self):
        for elapsed, skew in [(30.79, 0.5), (20, 10.71), (18, 0.1)]:
            row = dict(valid=True, elapsed_s=elapsed, snapshot_skew_s=skew,
                       validity={"cpu": True, "events": True}, issues=[])
            dc.check_window(row, 20)
            self.assertFalse(row["valid"])
            self.assertFalse(any(row["validity"].values()))

    def test_good_clock_preserves_independent_failures(self):
        row = dict(valid=False, elapsed_s=20.12, snapshot_skew_s=0.29,
                   validity={"cpu": True, "events": False}, issues=["missing_logs"])
        dc.check_window(row, 20)
        self.assertFalse(row["valid"])
        self.assertTrue(row["validity"]["cpu"])

    def test_missed_thread_sweep_is_not_complete(self):
        def sample(t):
            return dict(uptime_s=t, snapshot_skew_s=0.2)
        for times, valid in [([1, 2, 3], True), ([1, 3], False)]:
            result = dict(valid=True, validity={"thread_coverage": True}, issues=[])
            cadence = tc.check_cadence(sample(0), list(map(sample, times)), sample(4), 4, 1, result)
            self.assertEqual(3 - len(times), cadence["missed_samples"])
            self.assertEqual(valid, result["valid"])

    def test_single_cat_for_all_threads(self):
        adb = Mock()
        adb.allow.return_value = None
        _, issues = tc.collect_thread_table(adb, 123)
        self.assertIn("thread_stat_read_failed", issues)
        adb.allow.assert_called_once_with("cat /proc/123/task/*/stat", run_as=True, timeout=30.0)

    def test_incremental_cost_uses_matching_quiet_round_only(self):
        from summarize_matrix import summarize
        quiet = dict(arm="quiet", repeat=1, matched=True, receipts=0, display="Dozing",
                     seconds=120, app_cpu_s_min=2)
        steady = dict(quiet, arm="steady", receipts=100, app_cpu_s_min=7)
        no_control = dict(steady, repeat=2)
        missed = dict(steady, repeat=3, matched=False, app_cpu_s_min=50)
        stats = summarize([quiet, steady, no_control, missed])["steady"]
        self.assertEqual(2, stats["n"])
        self.assertEqual(1, stats["matched_pairs"])
        self.assertTrue(stats["insufficient"])
        self.assertAlmostEqual(100, stats["app_cpu_ms_per_receipt"]["median"])

    def test_non_matching_run_never_contributes_to_summary(self):
        from summarize_matrix import summarize
        rows = [dict(arm="steady", matched=False)]
        self.assertEqual(0, summarize(rows)["steady"]["n"])

    def test_thread_workload_verification_is_separate_from_coverage(self):
        from unittest.mock import patch
        adb = Mock()
        adb.shell.return_value = "mWakefulness=Dozing"
        run = {"start": {"epoch_s": 10}, "end": {"epoch_s": 30},
               "attribution": {"valid": False}}
        with patch.object(dc, "check_target"), patch.object(dc, "read_app_uid", return_value=10001), \
                patch.object(tc, "collect_thread_run", return_value=run), \
                patch.object(dc, "collect_log_window") as window:
            window.return_value = {"coverage": {"covered": True}, "counts": {"incoming_processing": 0}}
            traced = lab.trace(adb, Mock(clients=1), Mock(), None, "quiet", 20)
            self.assertTrue(traced["workload_verified"])
            self.assertFalse(traced["attribution"]["valid"])
            window.return_value["coverage"]["covered"] = False
            self.assertFalse(lab.trace(adb, Mock(clients=1), Mock(), None, "quiet", 20)["workload_verified"])

    def test_partial_metrics_never_impute_zero(self):
        from summarize_matrix import summarize
        quiet = dict(arm="quiet", repeat=1, matched=True, receipts=0, seconds=60,
                     display="Dozing", app_storage_mib_min=None, service_storage_mib_min=1)
        steady = dict(quiet, arm="steady", receipts=10, app_storage_mib_min=1,
                      service_storage_mib_min=3)
        stats = summarize([quiet, steady])["steady"]
        self.assertNotIn("app_storage_mib_per_receipt", stats)
        self.assertAlmostEqual(0.2, stats["service_storage_mib_per_receipt"]["median"])
