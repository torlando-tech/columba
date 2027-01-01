import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))

import device_collect as dc
import summarize_variant_matrix as summary
import variant_matrix as vm

SERIAL = "emulator-5554"


class FakeAdb:
    """Fake device client recording commands; no real adb process is touched."""

    def __init__(self, package="network.columba.app", props=None, installed=None,
                 marker=False, running=False, logtext="", uid="10123",
                 comm_names=None, consent_granted=False):
        self.package = package
        self.serial = None
        self.root_mode = False
        self.props = props or {"ro.kernel.qemu": "1", "ro.build.type": "userdebug"}
        self.installed = installed or {}
        self.marker = marker
        self.running = running
        self.logtext = logtext
        self.uid = uid
        self.comm_names = comm_names or {}
        self.consent_granted = consent_granted
        self.calls = []

    def shell(self, command, timeout=60.0):
        self.calls.append(("shell", command))
        if command.startswith("getprop "):
            return self.props.get(command.split(" ", 1)[1], "")
        return ""

    def run_as(self, command, timeout=60.0):
        self.calls.append(("run_as", command))
        return ""

    def allow(self, command, *, run_as=False, timeout=60.0):
        self.calls.append(("allow", command, run_as))
        if command == "id -u":
            return self.uid
        if command.startswith("pm path "):
            package = command.split()[2]
            return "package:/data/app/x.apk" if self.installed.get(package) else ""
        if command.startswith("test -f "):
            return "lab-owned" if self.marker else ""
        if command.startswith("logcat"):
            return self.logtext
        if command.startswith("pidof "):
            target = command.split()[1]
            if self.running and target == self.package:
                return "1234"
            if self.running and target == self.package + ":reticulum":
                return "5678"
            return ""
        if command.startswith("ls /proc/1234/task"):
            return "\n".join(self.comm_names)
        if command.startswith("cat /proc/1234/task/") and command.endswith("/comm"):
            tid = command.split("/")[4]
            return self.comm_names.get(tid, "")
        if command.endswith("shared_prefs/crash_data.xml"):
            return 'crash_reporting_consent" value="true' if self.consent_granted else ""
        if command.startswith("cat files/reticulum/"):
            return "type = TCPClientInterface\n"
        if command.startswith("ps -A"):
            return ""
        return ""


def fake_result(returncode=0, stdout="", stderr=""):
    return mock.Mock(returncode=returncode, stdout=stdout, stderr=stderr)


class ArmStateTests(unittest.TestCase):
    def spec(self, sentry=True):
        return {"package": "network.columba.app", "sentry": sentry}

    def adb_with_threads(self, *names):
        return FakeAdb(running=True, comm_names={str(i + 1): name for i, name in enumerate(names)})

    def test_detects_sentry_watchdog_thread(self):
        adb = self.adb_with_threads("|ANR-WatchDog|")
        with self.assertRaisesRegex(dc.DeviceError, "diagnostics initialized without consent"):
            vm.verify_arm_state(adb, self.spec())

    def test_detects_linux_truncated_shared_memory_sampler_thread(self):
        full_name = "columba-memory-diagnostics"
        truncated_name = full_name.encode("ascii")[:15].decode("ascii")
        self.assertEqual("columba-memory-", truncated_name)
        adb = self.adb_with_threads(truncated_name)
        with self.assertRaisesRegex(dc.DeviceError, "diagnostics initialized without consent"):
            vm.verify_arm_state(adb, self.spec())

    def test_unreadable_thread_list_cannot_verify_diagnostics(self):
        with self.assertRaisesRegex(dc.DeviceError, "without readable app threads"):
            vm.verify_arm_state(self.adb_with_threads(), self.spec())

    def test_no_sentry_build_must_also_have_no_sampler(self):
        with self.assertRaisesRegex(dc.DeviceError, "diagnostics initialized without consent"):
            vm.verify_arm_state(self.adb_with_threads("columba-memory-"), self.spec(sentry=False))

    def test_consent_alone_fails_even_if_no_sampler_is_running(self):
        adb = self.adb_with_threads("main")
        adb.consent_granted = True
        with self.assertRaisesRegex(dc.DeviceError, "consent must stay off"):
            vm.verify_arm_state(adb, self.spec())

    def test_clean_no_consent_state_has_neither_diagnostic_thread(self):
        state = vm.verify_arm_state(self.adb_with_threads("main"), self.spec())
        self.assertFalse(state["crash_reporting_consent_granted"])
        self.assertFalse(state["watchdog_thread_present"])
        self.assertFalse(state["memory_sampler_thread_present"])


class GuardTests(unittest.TestCase):
    def test_requires_explicit_serial(self):
        adb = FakeAdb()
        for serial in (None, ""):
            with self.assertRaisesRegex(dc.DeviceError, "explicit emulator serial"):
                vm.require_disposable_target(adb, serial, True)
        self.assertEqual(adb.calls, [])

    def test_requires_destructive_opt_in(self):
        adb = FakeAdb()
        with self.assertRaisesRegex(dc.DeviceError, "allow-destructive-provisioning"):
            vm.require_disposable_target(adb, SERIAL, False)
        self.assertEqual(adb.calls, [])

    def test_accepts_selected_userdebug_emulator_with_opt_in(self):
        adb = FakeAdb()
        vm.require_disposable_target(adb, SERIAL, True)
        self.assertEqual(adb.calls, [
            ("shell", "getprop ro.kernel.qemu"),
            ("shell", "getprop ro.build.type"),
        ])

    def test_rejects_phone_and_non_userdebug_build(self):
        phone = FakeAdb(props={"ro.kernel.qemu": "0", "ro.build.type": "userdebug"})
        with self.assertRaisesRegex(dc.DeviceError, "disposable userdebug emulator"):
            vm.require_disposable_target(phone, SERIAL, True)
        user = FakeAdb(props={"ro.kernel.qemu": "1", "ro.build.type": "user"})
        with self.assertRaisesRegex(dc.DeviceError, "disposable userdebug emulator"):
            vm.require_disposable_target(user, SERIAL, True)


class TargetProtectionTests(unittest.TestCase):
    def setUp(self):
        self._serial, self._allow = vm.ADB_SERIAL, vm.ALLOW_DESTRUCTIVE_PROVISION
        vm.ADB_SERIAL, vm.ALLOW_DESTRUCTIVE_PROVISION = SERIAL, True

    def tearDown(self):
        vm.ADB_SERIAL, vm.ALLOW_DESTRUCTIVE_PROVISION = self._serial, self._allow

    def test_populated_emulator_rejected_without_modification(self):
        package = "network.columba.app"
        adb = FakeAdb(package=package, installed={package: True}, marker=False)
        slot = {}
        with mock.patch.object(vm.subprocess, "run") as run:
            with self.assertRaisesRegex(dc.DeviceError, "refusing to uninstall"):
                vm.provision(adb, package, Path("/tmp/arm.apk"), 47556, slot)
            run.assert_not_called()
        self.assertFalse(slot.get("installed") or slot.get("mapped"))

    def test_rejected_installation_not_acquired_by_run_passes(self):
        arm = "noSentry-kotlin-release"
        package = vm.ARMS[arm]["package"]
        adb = FakeAdb(package=package, installed={package: True}, marker=False)
        args = mock.Mock(seed=1, peers=1, duration=1)
        with tempfile.TemporaryDirectory() as tmp:
            with mock.patch.object(vm, "build_adb", return_value=adb), \
                    mock.patch.object(vm, "stop_arm") as stop:
                valid, state, acquired = vm.run_passes(
                    arm, vm.ARMS[arm], Path(tmp), 47556, 1, ["quiet"],
                    args, Path(tmp), [])
                stop.assert_not_called()
        self.assertFalse(valid)
        self.assertEqual(state, {})
        self.assertFalse(acquired)

    def test_foreign_install_refused_before_delete(self):
        package = "network.columba.app"
        adb = FakeAdb(installed={package: True}, marker=False)
        with mock.patch.object(vm.subprocess, "run") as run:
            with self.assertRaisesRegex(dc.DeviceError, "harness lab marker"):
                vm.guarded_uninstall(adb, package)
            run.assert_not_called()

    def test_harness_owned_install_uninstalled_with_selected_serial(self):
        package = "network.columba.app"
        adb = FakeAdb(installed={package: True}, marker=True)
        calls = []

        def fake_run(argv, **kwargs):
            calls.append(argv)
            if "uninstall" in argv:
                adb.installed[argv[-1]] = False
            return fake_result()

        with mock.patch.object(vm.subprocess, "run", side_effect=fake_run):
            self.assertTrue(vm.guarded_uninstall(adb, package))
        self.assertEqual(calls, [["adb", "-s", SERIAL, "uninstall", package]])

    def test_absent_package_skips_uninstall(self):
        adb = FakeAdb(installed={})
        with mock.patch.object(vm.subprocess, "run") as run:
            self.assertFalse(vm.guarded_uninstall(adb, "network.columba.app"))
            run.assert_not_called()

    def test_root_seeded_app_data_ownership_restored_to_package_uid(self):
        package = "network.columba.app"
        adb = FakeAdb(uid="10123")
        vm.restore_app_ownership(adb, package)
        self.assertEqual(adb.calls, [
            ("allow", "id -u", True),
            ("shell", f"chown -R 10123:10123 /data/data/{package}/files/reticulum"),
        ])


class CleanupTests(unittest.TestCase):
    def setUp(self):
        self._serial = vm.ADB_SERIAL
        vm.ADB_SERIAL = SERIAL

    def tearDown(self):
        vm.ADB_SERIAL = self._serial

    def test_stop_arm_uses_shell_force_stop_and_verified_commands(self):
        package = "network.columba.app"
        adb = FakeAdb(package=package, running=False)
        calls = []

        def fake_run(argv, **kwargs):
            calls.append(argv)
            return fake_result(stdout="")

        with mock.patch.object(vm.subprocess, "run", side_effect=fake_run):
            vm.stop_arm(adb, package, 47555, verify_timeout=0.2)
        self.assertEqual(calls, [
            ["adb", "-s", SERIAL, "shell", "am", "force-stop", package],
            ["adb", "-s", SERIAL, "reverse", "--remove", "tcp:47555"],
            ["adb", "-s", SERIAL, "reverse", "--list"],
        ])
        # No bare `adb am force-stop` command anywhere.
        self.assertTrue(all("shell" in argv for argv in calls[:1]))
        self.assertFalse(any(argv[1] == "am" for argv in calls))

    def test_force_stop_failure_with_lingering_processes_raises(self):
        package = "network.columba.app"
        adb = FakeAdb(package=package, running=True)
        calls = []

        def fake_run(argv, **kwargs):
            calls.append(argv)
            if "force-stop" in argv:
                return fake_result(returncode=1, stderr="Error: unknown command")
            return fake_result(stdout="")

        with mock.patch.object(vm.subprocess, "run", side_effect=fake_run):
            with self.assertRaisesRegex(dc.DeviceError, "processes still running"):
                vm.stop_arm(adb, package, 47555, verify_timeout=0.05)

    def test_force_stop_failure_on_installed_package_raises_even_if_idle(self):
        package = "network.columba.app"
        adb = FakeAdb(package=package, running=False, installed={package: True})
        with mock.patch.object(vm.subprocess, "run",
                               side_effect=lambda argv, **kw: fake_result(1, stderr="bad")):
            with self.assertRaisesRegex(dc.DeviceError, "force-stop failed"):
                vm.stop_arm(adb, package, 47555, verify_timeout=0.05)

    def test_stale_reverse_mapping_raises(self):
        package = "network.columba.app"
        adb = FakeAdb(package=package, running=False)
        with mock.patch.object(vm.subprocess, "run",
                               side_effect=lambda argv, **kw: fake_result(
                                   stdout="UsbDevice[transport_id:1] tcp:47555 tcp:47555\n")):
            with self.assertRaisesRegex(dc.DeviceError, "still present"):
                vm.stop_arm(adb, package, 47555, verify_timeout=0.05)

    def test_teardown_slot_targets_only_its_own_arm_pair(self):
        slots = [
            {"adb": FakeAdb(package="network.columba.app.debug"),
             "package": "network.columba.app.debug", "port": 47555,
             "installed": True, "mapped": True, "provisioned": True},
            {"adb": FakeAdb(package="network.columba.app"),
             "package": "network.columba.app", "port": 47556,
             "installed": True, "mapped": True, "provisioned": True},
        ]
        with mock.patch.object(vm, "stop_arm") as stop, \
                mock.patch.object(vm, "guarded_uninstall") as uninstall:
            for slot in reversed(slots):
                self.assertEqual(vm.teardown_slot(slot), [])
            self.assertEqual(stop.call_args_list, [
                mock.call(slots[1]["adb"], "network.columba.app", 47556),
                mock.call(slots[0]["adb"], "network.columba.app.debug", 47555),
            ])
            uninstall.assert_not_called()

    def test_partial_provisioning_cleanup_stops_and_guarded_uninstalls(self):
        adb = FakeAdb(package="network.columba.app")
        slot = {"adb": adb, "package": "network.columba.app", "port": 47556,
                "installed": True, "mapped": True, "provisioned": False}
        with mock.patch.object(vm, "stop_arm") as stop, \
                mock.patch.object(vm, "guarded_uninstall") as uninstall:
            self.assertEqual(vm.teardown_slot(slot), [])
            stop.assert_called_once_with(adb, "network.columba.app", 47556)
            uninstall.assert_called_once_with(adb, "network.columba.app")

    def test_rejected_target_slot_does_no_modification(self):
        slot = {"adb": FakeAdb(), "package": "network.columba.app", "port": 47556,
                "installed": False, "mapped": False, "provisioned": False}
        with mock.patch.object(vm, "stop_arm") as stop, \
                mock.patch.object(vm, "guarded_uninstall") as uninstall:
            self.assertEqual(vm.teardown_slot(slot), [])
            stop.assert_not_called()
            uninstall.assert_not_called()


class SequentialCleanupRegistrationTests(unittest.TestCase):
    def setUp(self):
        self._serial, self._allow = vm.ADB_SERIAL, vm.ALLOW_DESTRUCTIVE_PROVISION
        self._tmp = tempfile.TemporaryDirectory()
        self.out = Path(self._tmp.name) / "out"
        self.apk_dir = Path(self._tmp.name) / "apks"
        self.apk_dir.mkdir()

    def tearDown(self):
        vm.ADB_SERIAL, vm.ALLOW_DESTRUCTIVE_PROVISION = self._serial, self._allow
        self._tmp.cleanup()

    def _argv(self, arm):
        spec = vm.ARMS[arm]
        (self.apk_dir / spec["apk"]).touch()
        return ["variant_matrix.py", "--out", str(self.out),
                "--apk-dir", str(self.apk_dir), "--serial", SERIAL,
                "--allow-destructive-provisioning", "--arms", arm]

    def test_rejected_sequential_installation_not_registered_for_cleanup(self):
        arm = "noSentry-kotlin-release"
        with mock.patch.object(sys, "argv", self._argv(arm)), \
                mock.patch.object(vm, "require_profile_interpreter"), \
                mock.patch.object(vm, "run_passes",
                                   return_value=(False, {}, False)), \
                mock.patch.object(vm, "stop_arm") as stop:
            self.assertEqual(vm.main(), 1)
            stop.assert_not_called()
        index = json.loads((self.out / "index.json").read_text())
        self.assertFalse(index["valid"])
        self.assertEqual(index["arm_states"], {arm: {}})

    def test_sentry_only_refuses_non_emulator_with_lab_marker(self):
        arm = "sentry-python-release"
        package = vm.ARMS[arm]["package"]
        adb = FakeAdb(package=package,
                      props={"ro.kernel.qemu": "0", "ro.build.type": "userdebug"},
                      installed={package: True}, marker=True)
        with mock.patch.object(sys, "argv", self._argv(arm)), \
                mock.patch.object(vm, "require_profile_interpreter"), \
                mock.patch.object(vm, "build_adb", return_value=adb), \
                mock.patch.object(vm.subprocess, "run") as run:
            self.assertEqual(vm.main(), 1)
            run.assert_not_called()
        index = json.loads((self.out / "index.json").read_text())
        self.assertFalse(index["valid"])
        self.assertTrue(index["arm_errors"])
        self.assertIn("refusing to provision", index["arm_errors"][0])

    def test_acquired_sequential_installation_registered_for_cleanup(self):
        arm = "noSentry-kotlin-release"
        package = vm.ARMS[arm]["package"]
        adb = FakeAdb(package=package)
        with mock.patch.object(sys, "argv", self._argv(arm)), \
                mock.patch.object(vm, "require_profile_interpreter"), \
                mock.patch.object(vm, "run_passes",
                                   return_value=(True, {"ok": True}, True)), \
                mock.patch.object(vm, "build_adb", return_value=adb), \
                mock.patch.object(vm, "stop_arm") as stop:
            self.assertEqual(vm.main(), 0)
        stop.assert_called_once_with(adb, package, 47556)
        index = json.loads((self.out / "index.json").read_text())
        self.assertTrue(index["valid"])
        self.assertEqual(index["arm_states"], {arm: {"ok": True}})


class WorkerLifecycleTests(unittest.TestCase):
    class FakeStream:
        def __init__(self, lines):
            self.lines = list(lines)

        def readline(self):
            return self.lines.pop(0) if self.lines else ""

    class FakeStdin:
        def __init__(self, error=None):
            self.error = error
            self.written = []

        def write(self, text):
            if self.error is not None:
                raise self.error
            self.written.append(text)

        def flush(self):
            pass

    class FakeProcess:
        def __init__(self, lines, poll_rc=None, stdin_error=None, wait_timeouts=None):
            self.stdout = WorkerLifecycleTests.FakeStream(lines)
            self.stdin = WorkerLifecycleTests.FakeStdin(stdin_error)
            self._poll_rc = poll_rc
            self.killed = False
            self.waits = 0
            self._wait_timeouts = list(wait_timeouts or [])

        def poll(self):
            return self._poll_rc

        def wait(self, timeout=None):
            self.waits += 1
            if timeout in self._wait_timeouts:
                raise subprocess.TimeoutExpired("worker", timeout)
            return 0

        def kill(self):
            self.killed = True

    def test_worker_warmup_failure_terminates_child(self):
        process = self.FakeProcess([
            json.dumps({"ready": True, "peers": 48}),
            json.dumps({"warmed": False, "error": "warmup send failed"}),
        ])
        with mock.patch.object(vm.subprocess, "Popen", return_value=process):
            with self.assertRaisesRegex(dc.DeviceError, "worker warmup failed"):
                vm.spawn_worker("noSentry-python-debug", 47555, 1, 48)
        self.assertEqual(process.stdin.written, ["QUIT\n"])

    def test_worker_popen_failure_removes_temporary_config_dir(self):
        arm = "test-launch-arm"
        with mock.patch.object(vm.subprocess, "Popen", side_effect=OSError("spawn failed")):
            with self.assertRaisesRegex(OSError, "spawn failed"):
                vm.spawn_worker(arm, 47555, 1, 48)
        self.assertEqual(list(Path("/tmp").glob(f"columba-18-{arm}-*")), [])
        Path(f"/tmp/columba-18-{arm}.worker.log").unlink(missing_ok=True)

    def test_worker_log_open_failure_removes_temporary_config_dir(self):
        arm = "test-log-arm"
        with mock.patch.object(Path, "open", side_effect=OSError("log open failed")):
            with self.assertRaisesRegex(OSError, "log open failed"):
                vm.spawn_worker(arm, 47555, 1, 48)
        self.assertEqual(list(Path("/tmp").glob(f"columba-18-{arm}-*")), [])
        Path(f"/tmp/columba-18-{arm}.worker.log").unlink(missing_ok=True)

    def test_worker_startup_failure_removes_temporary_config_dir(self):
        arm = "test-fail-arm"
        process = self.FakeProcess([
            json.dumps({"ready": True, "peers": 48}),
            json.dumps({"warmed": False, "error": "warmup send failed"}),
        ])
        with mock.patch.object(vm.subprocess, "Popen", return_value=process):
            with self.assertRaisesRegex(dc.DeviceError, "worker warmup failed"):
                vm.spawn_worker(arm, 47555, 1, 48)
        self.assertEqual(list(Path("/tmp").glob(f"columba-18-{arm}-*")), [])
        Path(f"/tmp/columba-18-{arm}.worker.log").unlink(missing_ok=True)

    def test_repeated_spawning_gets_fresh_config_dirs_and_teardown_removes_them(self):
        arm = "test-fresh-arm"
        processes = [
            self.FakeProcess([
                json.dumps({"ready": True, "peers": 48}),
                json.dumps({"warmed": True}),
            ]),
            self.FakeProcess([
                json.dumps({"ready": True, "peers": 48}),
                json.dumps({"warmed": True}),
            ]),
        ]
        with mock.patch.object(vm.subprocess, "Popen", side_effect=processes):
            first = vm.spawn_worker(arm, 47555, 1, 48)
            second = vm.spawn_worker(arm, 47556, 1, 48)
        first_dir, second_dir = first[4], second[4]
        self.assertNotEqual(first_dir, second_dir)
        self.assertTrue(first_dir.is_dir() and second_dir.is_dir())
        for result in (first, second):
            process, stdin, _, _, configdir = result
            slot = {"process": process, "stdin": stdin, "configdir": configdir,
                    "installed": False, "mapped": False, "provisioned": False}
            self.assertEqual(vm.teardown_slot(slot), [])
        self.assertFalse(first_dir.exists())
        self.assertFalse(second_dir.exists())
        Path(f"/tmp/columba-18-{arm}.worker.log").unlink(missing_ok=True)

    def test_worker_eof_during_warmup_terminates_child(self):
        process = self.FakeProcess([json.dumps({"ready": True})])
        with mock.patch.object(vm.subprocess, "Popen", return_value=process):
            with self.assertRaisesRegex(dc.DeviceError, "exited before warmup reply"):
                vm.spawn_worker("noSentry-python-debug", 47555, 1, 48)
        self.assertEqual(process.stdin.written, ["QUIT\n"])

    def test_terminate_worker_tolerates_already_exited_process(self):
        process = self.FakeProcess([], poll_rc=0)
        self.assertEqual(vm.terminate_worker(process, process.stdin), [])
        self.assertEqual(process.stdin.written, [])
        self.assertEqual(process.killed, False)

    def test_terminate_worker_tolerates_closed_input_pipe(self):
        process = self.FakeProcess([], poll_rc=None, stdin_error=BrokenPipeError())
        self.assertEqual(vm.terminate_worker(process, process.stdin), [])
        self.assertEqual(process.waits, 1)

    def test_terminate_worker_kills_unresponsive_worker(self):
        process = self.FakeProcess([], poll_rc=None, wait_timeouts=[30.0])
        self.assertEqual(vm.terminate_worker(process, process.stdin), [])
        self.assertTrue(process.killed)


class WarmupCalibrationTests(unittest.TestCase):
    def _adb(self, logtext):
        return FakeAdb(logtext=logtext)

    @staticmethod
    def _lines(per_destinations):
        return "\n".join(
            f"1000.0 1 1 I MessageCollector: Processing announce: destHash={dest}"
            for dest, count in per_destinations.items() for _ in range(count)
        )

    def test_uniform_duplicate_lines_calibrate_multiplier(self):
        destinations = {f"{i:08x}": 2 for i in range(48)}
        adb = self._adb(self._lines(destinations))
        self.assertEqual(vm.measure_warmup_multiplier(adb, 48, 1000.0), 2.0)
        # One logging statement per event calibrates to 1.0.
        adb = self._adb(self._lines({f"{i:08x}": 1 for i in range(48)}))
        self.assertEqual(vm.measure_warmup_multiplier(adb, 48, 1000.0), 1.0)

    def test_partial_warmup_coverage_rejected_not_normalized(self):
        # 48 admitted announces but receipts cover only 24 destinations (48
        # lines, 2 per dest): would previously yield receipts/warmed = 1.0 or
        # 0.5-style permissive multipliers. Reject incomplete coverage.
        destinations = {f"{i:08x}": 2 for i in range(24)}
        adb = self._adb(self._lines(destinations))
        with self.assertRaisesRegex(dc.DeviceError, "incomplete warmup coverage"):
            vm.measure_warmup_multiplier(adb, 48, 1000.0)

    def test_nonuniform_destination_counts_rejected(self):
        destinations = {f"{i:08x}": 2 for i in range(47)}
        destinations["deadbeef"] = 1
        adb = self._adb(self._lines(destinations))
        with self.assertRaisesRegex(dc.DeviceError, "non-uniform"):
            vm.measure_warmup_multiplier(adb, 48, 1000.0)

    def test_empty_log_and_zero_warmup_rejected(self):
        with self.assertRaisesRegex(dc.DeviceError, "zero announces"):
            vm.measure_warmup_multiplier(FakeAdb(), 0, 1000.0)
        with self.assertRaisesRegex(dc.DeviceError, "returned nothing"):
            vm.measure_warmup_multiplier(self._adb(""), 48, 1000.0)


class WindowValidationTests(unittest.TestCase):
    def test_calibrated_duplicate_receipts_are_valid(self):
        issues = vm.window_issues(
            "steady", 2.0, 144, 5000, 1, 0.01,
            receipts=288, distinct=48, expected_distinct=48, reconnect_attempts=0,
        )
        self.assertEqual(issues, [])

    def test_one_statement_per_event_kotlin_window_is_valid(self):
        issues = vm.window_issues(
            "steady", 1.0, 144, 5000, 1, 0.01,
            receipts=144, distinct=48, expected_distinct=48, reconnect_attempts=0,
        )
        self.assertEqual(issues, [])

    def test_partial_event_loss_is_not_normalized_away(self):
        issues = vm.window_issues(
            "steady", 2.0, 144, 5000, 1, 0.01,
            receipts=144, distinct=24, expected_distinct=48, reconnect_attempts=0,
        )
        self.assertIn("event_coverage_differs expected=48 observed=24", issues)
        self.assertIn("receipt_count_differs expected=288", issues)

    def test_duplicate_receipts_beyond_multiplier_flagged(self):
        issues = vm.window_issues(
            "steady", 2.0, 144, 5000, 1, 0.01,
            receipts=576, distinct=48, expected_distinct=48, reconnect_attempts=0,
        )
        self.assertIn("receipt_count_differs expected=288", issues)

    def test_quiet_window_with_receipts_flagged(self):
        issues = vm.window_issues(
            "quiet", 2.0, 0, 0, 1, 0.01,
            receipts=2, distinct=1, expected_distinct=0, reconnect_attempts=0,
        )
        self.assertIn("receipt_count_differs expected=0", issues)
        self.assertIn("event_coverage_differs expected=0 observed=1", issues)

    def test_refusal_window_requires_no_receipts_and_reconnect_marker(self):
        ok = vm.window_issues(
            "refusal", 2.0, 0, 0, None, 0.0,
            receipts=0, distinct=0, expected_distinct=0, reconnect_attempts=2,
        )
        self.assertEqual(ok, [])
        issues = vm.window_issues(
            "refusal", 2.0, 0, 0, None, 0.0,
            receipts=4, distinct=0, expected_distinct=0, reconnect_attempts=0,
        )
        self.assertIn("refusal_window_should_be_traffic_free", issues)
        self.assertIn("refusal_not_observed", issues)

    def test_nonpositive_multiplier_raises(self):
        with self.assertRaisesRegex(dc.DeviceError, "multiplier is not positive"):
            vm.window_issues(
                "steady", 0.0, 144, 5000, 1, 0.01,
                receipts=144, distinct=48, expected_distinct=48, reconnect_attempts=0,
            )


def minimal_window_record(arm="arm", mode="steady", repeat=1, receipts=144,
                          multiplier=1.0, total_cpu=1.4):
    interval = {
        "valid": True,
        "status": "ok",
        "issues": [],
        "elapsed_s": 120.0,
        "snapshot_skew_s": 0.1,
        "cpu_s": {"app": total_cpu * 0.7, "service": total_cpu * 0.3,
                  "total": total_cpu},
        "db_statements": {"app": 10, "service": 5, "total": 15},
        "db_execution_ms": {"app": 1.0, "service": 0.5, "total": 1.5},
        "io_s": {
            "app": {"rchar": 0, "wchar": 524288, "read_bytes": 0,
                    "write_bytes": 1048576},
            "service": {"rchar": 0, "wchar": 0, "read_bytes": 0, "write_bytes": 0},
        },
        "validity": {
            "cpu": True, "sql_statements": True, "sql_execution_ms": True,
            "io_logical": True, "io_storage": True, "events": True,
        },
    }
    return {
        "arm": arm, "mode": mode, "repeat": repeat,
        "interval": interval,
        "logs": {"counts": {"incoming_processing": receipts}},
        "log_shape": {
            "lines": 100, "bytes": 2000, "by_severity": {},
            "bytes_by_severity": {}, "by_category": {},
            "bytes_by_category": {}, "gc_lines": 3,
        },
        "scheduled": 144, "tx_bytes": 5000,
        "comparison_issues": [], "receipts_per_event": multiplier,
    }


class SummaryTests(unittest.TestCase):
    def test_missing_window_file_becomes_error_record(self):
        index = {"arms": ["arm"], "valid": False,
                 "results": [{"arm": "arm", "mode": "steady", "repeat": 1,
                              "path": "arm-steady-1.json"}]}
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp)
            (out / "index.json").write_text(json.dumps(index))
            rows, loaded_index, _ = summary.load_run(out)
            self.assertEqual(rows, [{"arm": "arm", "mode": "steady", "repeat": 1,
                                     "error": "missing_window_file"}])
            compact_rows = [summary.compact(r) for r in rows if "error" not in r]
            result = summary.summarize(compact_rows, loaded_index, rows)
            self.assertEqual(result["arms"]["arm"]["meta"]["errors"], 1)
            steady = result["arms"]["arm"]["steady"]
            self.assertEqual(steady["n"], 0)
            self.assertTrue(steady["insufficient"])

    def test_missing_window_file_invalidates_valid_index(self):
        index = {"arms": ["arm"], "workloads": ["steady"], "passes": 1,
                 "valid": True,
                 "results": [{"arm": "arm", "mode": "steady", "repeat": 1,
                              "path": "arm-steady-1.json"}]}
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp)
            (out / "index.json").write_text(json.dumps(index))
            rows, loaded_index, _ = summary.load_run(out)
            compact_rows = [summary.compact(r) for r in rows if "error" not in r]
            result = summary.summarize(compact_rows, loaded_index, rows)
        self.assertEqual(result["arms"]["arm"]["meta"]["errors"], 1)
        self.assertFalse(result["run_valid"])

    def test_missing_expected_window_marks_run_invalid(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp)
            record = minimal_window_record(arm="arm", mode="steady", repeat=1)
            (out / "arm-steady-1.json").write_text(json.dumps(record))
            index = {"arms": ["arm"], "workloads": ["steady"], "passes": 2,
                     "valid": True,
                     "results": [{"arm": "arm", "mode": "steady", "repeat": 1,
                                  "path": "arm-steady-1.json"}]}
            (out / "index.json").write_text(json.dumps(index))
            rows, loaded_index, _ = summary.load_run(out)
            compact_rows = [summary.compact(r) for r in rows if "error" not in r]
            result = summary.summarize(compact_rows, loaded_index, rows)
        self.assertEqual(result["arms"]["arm"]["meta"]["errors"], 0)
        self.assertFalse(result["run_valid"])

    def test_partial_or_invalid_quiet_pairs_are_flagged(self):
        rows = [
            {"arm": "arm", "mode": "steady", "repeat": repeat, "matched": True,
             "total_cpu_s_min": 6.0 + repeat, "issues": []}
            for repeat in (1, 2, 3)
        ] + [
            {"arm": "arm", "mode": "quiet", "repeat": 1, "matched": True,
             "total_cpu_s_min": 2.0, "issues": []},
            {"arm": "arm", "mode": "quiet", "repeat": 2, "matched": False,
             "total_cpu_s_min": None, "issues": ["receipt_count_differs expected=0"]},
            {"arm": "arm", "mode": "quiet", "repeat": 3, "matched": True,
             "total_cpu_s_min": 3.0, "issues": []},
        ]
        stats = summary.group_stats(rows, "steady", "arm")
        quiet = stats["total_cpu_s_min_quiet_subtracted"]
        self.assertEqual(quiet["paired_repeats"], [1, 3])
        self.assertEqual(quiet["unpaired_repeats"], [2])
        self.assertTrue(quiet["quiet_pairs_incomplete"])
        self.assertTrue(quiet["insufficient"])
        self.assertEqual(quiet["n"], 2)

    def test_cost_per_event_normalizes_one_and_two_statements(self):
        kotlin = summary.compact(minimal_window_record(
            arm="noSentry-kotlin-release", receipts=144, multiplier=1.0, total_cpu=1.4,
        ))
        python = summary.compact(minimal_window_record(
            arm="noSentry-python-release", receipts=288, multiplier=2.0, total_cpu=1.4,
        ))
        self.assertEqual(kotlin["total_cpu_s_per_event"], python["total_cpu_s_per_event"])
        self.assertAlmostEqual(kotlin["total_cpu_s_per_event"], 1.4 / 144)
        self.assertAlmostEqual(python["total_cpu_s_per_receipt"], 1.4 / 288)
        self.assertAlmostEqual(kotlin["total_cpu_s_per_receipt"], 1.4 / 144)

    def test_missing_multiplier_leaves_per_event_unavailable(self):
        compact_row = summary.compact(minimal_window_record(
            receipts=288, multiplier=None, total_cpu=1.4,
        ))
        self.assertIsNone(compact_row["total_cpu_s_per_event"])
        self.assertIsNotNone(compact_row["total_cpu_s_per_receipt"])

    def test_log_severity_and_category_breakdowns_are_aggregated(self):
        record = minimal_window_record()
        record["log_shape"].update({
            "by_severity": {"I": 80, "W": 20},
            "bytes_by_severity": {"I": 1600, "W": 400},
            "by_category": {"columba": 60, "selinux_audit": 30, "other": 10},
            "bytes_by_category": {"columba": 1200, "selinux_audit": 600, "other": 200},
        })
        rows = [summary.compact(record) for repeat in (1, 2, 3)]
        self.assertEqual(rows[0]["log_lines_I"], 80)
        self.assertEqual(rows[0]["log_bytes_columba"], 1200)
        stats = summary.group_stats(rows, "steady", "arm")
        self.assertEqual(stats["log_lines_I"]["median"], 80)
        self.assertEqual(stats["log_bytes_I"]["median"], 1600)
        self.assertEqual(stats["log_lines_columba"]["median"], 60)
        self.assertEqual(stats["log_bytes_columba"]["median"], 1200)
        self.assertEqual(stats["log_severity"]["I"]["median"], 80)
        self.assertEqual(stats["log_bytes_severity"]["W"]["median"], 400)
        self.assertEqual(stats["log_category"]["selinux_audit"]["median"], 30)
        self.assertEqual(stats["log_bytes_category"]["columba"]["median"], 1200)

    def test_logical_write_rate_exported_and_gated_by_validity(self):
        record = minimal_window_record()
        row = summary.compact(record)
        self.assertAlmostEqual(row["app_logical_mib_min"], 0.25)
        self.assertEqual(row["service_logical_mib_min"], 0.0)
        self.assertAlmostEqual(row["logical_mib_min"], 0.25)
        self.assertAlmostEqual(row["app_storage_mib_min"], 0.5)
        self.assertEqual(row["log_bytes_per_min"], 1000.0)
        rows = [summary.compact(minimal_window_record(repeat=r)) for r in (1, 2, 3)]
        stats = summary.group_stats(rows, "steady", "arm")
        self.assertAlmostEqual(stats["logical_mib_min"]["median"], 0.25)
        self.assertAlmostEqual(stats["app_logical_mib_min"]["median"], 0.25)
        complete = summary.summarize(
            rows, {"arms": ["arm"], "workloads": ["steady"], "passes": 3,
                   "valid": True}, rows)
        self.assertTrue(complete["run_valid"])
        record["interval"]["validity"]["io_logical"] = False
        row = summary.compact(record)
        self.assertIsNone(row["app_logical_mib_min"])
        self.assertIsNone(row["service_logical_mib_min"])
        self.assertIsNone(row["logical_mib_min"])
        self.assertAlmostEqual(row["storage_mib_min"], 0.5)

    def test_logical_write_rates_reach_csv(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "run"
            out.mkdir()
            results = []
            for repeat in (1, 2, 3):
                path = out / f"arm-steady-{repeat}.json"
                path.write_text(json.dumps(
                    minimal_window_record(arm="arm", mode="steady", repeat=repeat)))
                results.append({"arm": "arm", "mode": "steady", "repeat": repeat,
                                "path": path.name})
            (out / "index.json").write_text(json.dumps(
                {"arms": ["arm"], "valid": True, "results": results}))
            csv_path = Path(tmp) / "summary.csv"
            argv = ["summarize_variant_matrix.py", str(out), "--csv", str(csv_path)]
            with mock.patch.object(sys, "argv", argv), \
                    mock.patch("builtins.print"):
                self.assertEqual(summary.main(), 0)
            header = csv_path.read_text().splitlines()[0].split(",")
            self.assertIn("logical_mib_min", header)
            self.assertIn("app_logical_mib_min", header)
            self.assertIn("service_logical_mib_min", header)

    def test_invalid_elapsed_leaves_rates_unavailable_without_dividing(self):
        for elapsed in (None, 0.0, -5.0):
            record = minimal_window_record()
            record["interval"]["elapsed_s"] = elapsed
            row = summary.compact(record)
            self.assertIsNone(row["log_bytes_per_min"])
            self.assertIsNone(row["total_cpu_s_min"])
            self.assertIsNone(row["app_logical_mib_min"])
            self.assertIsNone(row["storage_mib_min"])


if __name__ == "__main__":
    unittest.main()
