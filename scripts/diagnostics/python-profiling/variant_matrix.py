#!/usr/bin/env python3
"""Plan 18 build-variant arms: attribute debug overhead, packaged SDK cost and
diagnostic logging costs across build variants on a disposable root-mode device.

Arms (docs/battery-plans/18-diagnostics.md):

- ``noSentry-python-debug``   network.columba.app.debug — the original phase-10
  measurement setup (debuggable, coverage, LeakCanary, StrictMode, pseudo
  locales). R8 keeps every Log call in release, and no facade or runtime level
  gate exists, so this arm is the debug cost reference, not a logging baseline.
- ``noSentry-python-release`` network.columba.app — dev-signed release build on
  a disposable profile; estimates the combined debug-versus-release gap.
- ``sentry-python-release``   network.columba.app — packaged SDK, consent off,
  empty DSN, and SENTRY_AUTH_TOKEN unset so no mapping/symbol upload task can
  run; isolates the incremental SDK cost in that consent state. The SDK arm is
  never treated as consented telemetry.
- ``noSentry-kotlin-release`` network.columba.app.kt — context for the backend
  comparison; traffic and feature differences are reported, not attributed.

The two noSentry python arms have distinct application IDs, so they run
side-by-side with independent ports/servers, alternating window order across
passes. The sentry arm shares its application ID with the release arm, so it
runs in its own sequential pass after that slot is swapped. Every arm starts
from an equivalent state: fresh install, pre-seeded ``files/reticulum/config``
with exactly one TCP client (``adb reverse`` to the arm's host port),
onboarding skipped through the UI, the skip-added AutoInterface disabled,
service restarted, 48-peer warmup. Workload windows reuse the phase-10
machinery: quiet, steady (1.2 events/s) and bursty at the same mean, plus a
controlled ``refusal`` failure workload: ``adb reverse --remove`` plus a
server-side ``DROP`` of the accepted connection leaves the device-side port
refusing, exercising the reconnect retry path. Arms alternate and workload
order rotates across at least three
120 s windows per workload. Counters are the phase-10 boundary snapshots plus
per-window log severity/byte accounting. Raw log text is never exported.

Requires: the profiling venv interpreter from ``setup_env.sh`` (workers inherit
``sys.executable``, so a system interpreter is refused before provisioning), an
explicitly selected emulator serial (``--serial``), the explicit
``--allow-destructive-provisioning`` opt-in, a disposable userdebug emulator
(``ro.kernel.qemu=1``, ``ro.build.type=userdebug``), ``adb`` on PATH, and
pre-built dev-signed arm APKs (build_arms.sh). Installed arm packages carry a
lab marker written by the harness; uninstalls refuse any installed package
without that marker, so existing personal data is never deleted. Every adb call
targets the selected serial and never touches a production signing credential.
"""
from __future__ import annotations

import argparse
import json
import re
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path
from typing import Any, IO

SCRIPT_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPT_DIR))

import cpu_metrics as cm  # noqa: E402
import device_collect as dc  # noqa: E402
import private_workload as workload  # noqa: E402

WORKLOADS = ("quiet", "steady", "bursty", "refusal")
INTERLEAVED_PORTS = {"noSentry-python-debug": 47555, "noSentry-python-release": 47556}
SKIP_TAP = (983, 220)  # Onboarding "Skip" on the 1080x2400 AVD (columba-device-verify)
ACTIVITY = "network.columba.app.MainActivity"
WORKER = SCRIPT_DIR / "workload_worker.py"
# The worker runs under the interpreter that runs this harness, so a custom
# COLUMBA_PROFILING_VENV (see setup_env.sh) is honored instead of a hardcoded
# venv path that may not exist.
PY = Path(sys.executable)
_SEQUENTIAL_PORT_BASE = 47556
# Target isolation: every adb call carries an explicitly selected emulator
# serial, and destructive provisioning requires an explicit opt-in.
ADB_SERIAL: str | None = None
ALLOW_DESTRUCTIVE_PROVISION = False
# Written into the app's data directory immediately after this harness installs
# an arm package. Existing installations without this marker are refused before
# any uninstall, so months of data on a developer's emulator cannot be deleted.
LAB_MARKER = "files/reticulum/.columba-18-lab-marker"

ARMS: dict[str, dict[str, Any]] = {
    "noSentry-python-debug": {
        "package": "network.columba.app.debug",
        "apk": "app-noSentry-pythonBackend-x86_64-debug.apk",
        "sentry": False,
    },
    "noSentry-python-release": {
        "package": "network.columba.app",
        "apk": "app-noSentry-pythonBackend-x86_64-release.apk",
        "sentry": False,
    },
    "sentry-python-release": {
        "package": "network.columba.app",
        "apk": "app-sentry-pythonBackend-x86_64-release.apk",
        "sentry": True,
    },
    "noSentry-kotlin-release": {
        "package": "network.columba.app.kt",
        "apk": "app-noSentry-kotlinBackend-x86_64-release.apk",
        "sentry": False,
    },
}

PROVISION_CONFIG = (
    "[interfaces]\n"
    "\n"
    "[[Phase18]]\n"
    "type = TCPClientInterface\n"
    "enabled = yes\n"
    "target_host = 127.0.0.1\n"
    "target_port = {port}\n"
    "mode = full\n"
)


def adb_cmd(argv: list[str], timeout: float = 300.0, check: bool = True) -> str:
    prefix = ["-s", ADB_SERIAL] if ADB_SERIAL else []
    result = subprocess.run(
        ["adb", *prefix, *argv], capture_output=True, text=True,
        timeout=timeout, check=False,
    )
    if check and result.returncode != 0:
        raise dc.DeviceError(
            f"adb {' '.join(argv[:2])} failed: {(result.stderr or result.stdout).strip()}"
        )
    return result.stdout


def build_adb(package: str, serial: str | None = None) -> dc.AdbClient:
    """Root-mode client bound to one explicitly selected serial: release-like
    packages cannot run-as; a disposable userdebug emulator's root shell reads
    the same evidence run-as would."""
    client = dc.AdbClient(serial=serial or ADB_SERIAL, package=package)
    client.root_mode = True
    return client


def require_profile_interpreter(executable: str | Path) -> None:
    """Workers inherit sys.executable; a system interpreter lacks the pinned
    RNS/LXMF distributions and would fail after provisioning has started."""
    probe = subprocess.run(
        [str(executable), "-c",
         "from importlib.metadata import distribution; "
         "distribution('rns'); distribution('lxmf')"],
        capture_output=True, text=True, timeout=30, check=False,
    )
    if probe.returncode != 0:
        raise SystemExit(
            "variant_matrix.py must run under the profiling venv interpreter "
            "created by setup_env.sh (workers inherit sys.executable)"
        )


def require_disposable_target(
    adb: dc.AdbClient, serial: str | None, allow_destructive: bool
) -> None:
    """Refuse provisioning unless a serial was explicitly selected, destructive
    provisioning was explicitly opted into, and the target is the disposable
    userdebug emulator. Runs before any uninstall."""
    if not serial:
        raise dc.DeviceError(
            "an explicit emulator serial is required (--serial); refusing to use a default adb target"
        )
    if not allow_destructive:
        raise dc.DeviceError(
            "destructive provisioning removes installed lab packages; "
            "pass --allow-destructive-provisioning to opt in"
        )
    qemu = adb.shell("getprop ro.kernel.qemu", timeout=15.0).strip()
    build_type = adb.shell("getprop ro.build.type", timeout=15.0).strip()
    if qemu != "1" or build_type != "userdebug":
        raise dc.DeviceError(
            f"refusing to provision: not the disposable userdebug emulator "
            f"(ro.kernel.qemu={qemu!r}, ro.build.type={build_type!r})"
        )


def package_installed(adb: dc.AdbClient, package: str) -> bool:
    text = adb.allow(f"pm path {package}", timeout=15.0) or ""
    return "package:" in text


def harness_marker_present(adb: dc.AdbClient) -> bool:
    text = adb.allow(
        f"test -f {LAB_MARKER} && echo lab-owned", run_as=True, timeout=10.0
    ) or ""
    return "lab-owned" in text


def restore_app_ownership(adb: dc.AdbClient, package: str) -> None:
    """Give root-seeded app data back to the package UID before launching.

    Root-mode provisioning creates ``files/reticulum`` and its seed files as
    root; the Python backend runs as the app UID and must be able to create
    ``reticulum/config`` and ``lxmf`` beneath that folder.
    """
    uid = dc.read_app_uid(adb)
    if uid is None or not 10000 <= uid < 100000:
        raise dc.DeviceError(f"Cannot read {package} UID to restore app data ownership")
    adb.shell(f"chown -R {uid}:{uid} /data/data/{package}/files/reticulum", timeout=15.0)


def guarded_uninstall(adb: dc.AdbClient, package: str, timeout: float = 90.0) -> bool:
    """Uninstall only a harness-provisioned package on a disposable target.

    Enforces the disposable-target check (explicit serial, opt-in, userdebug
    emulator) before any modification, then refuses an installed package without
    the lab marker before running the uninstall command, so a populated
    emulator's existing data is never deleted. Returns False when the package is
    already absent.
    """
    require_disposable_target(adb, ADB_SERIAL, ALLOW_DESTRUCTIVE_PROVISION)
    if not package_installed(adb, package):
        return False
    if not harness_marker_present(adb):
        raise dc.DeviceError(
            f"refusing to uninstall {package}: installed data does not carry the "
            f"harness lab marker ({LAB_MARKER}); not provisioned by this harness"
        )
    adb_cmd(["uninstall", package], timeout=timeout)
    if package_installed(adb, package):
        raise dc.DeviceError(f"uninstall of {package} left the package installed")
    return True


def wait_for_skip(adb: dc.AdbClient, timeout_s: float = 90.0) -> None:
    # The XML arrives only through exec-out: plain `adb shell` prints just the
    # "dumped to" confirmation line.
    deadline = time.monotonic() + timeout_s
    while time.monotonic() < deadline:
        dump = adb_cmd(["exec-out", "uiautomator", "dump", "/dev/tty"], timeout=25.0)
        if 'text="Skip"' in dump:
            adb.shell(f"input tap {SKIP_TAP[0]} {SKIP_TAP[1]}", timeout=15.0)
            return
        time.sleep(1.0)
    raise dc.DeviceError("Onboarding Skip button never appeared")


def disable_auto_interface(adb: dc.AdbClient) -> None:
    """Skip-onboarding inserts an AutoInterface; disable it so windows stay quiet."""
    adb.run_as(
        "sqlite3 databases/interface_database "
        "\"UPDATE interfaces SET enabled=0 WHERE type='AutoInterface';\"",
        timeout=15.0,
    )
    enabled = adb.run_as(
        "sqlite3 databases/interface_database "
        "\"SELECT COUNT(*) FROM interfaces WHERE enabled=1;\"",
        timeout=15.0,
    )
    if enabled.strip() != "1":
        raise dc.DeviceError(f"Expected exactly one enabled interface, got {enabled.strip()!r}")


def ensure_screen_awake(adb: dc.AdbClient) -> None:
    state = dc._shell_match(adb.shell("dumpsys power"), r"mWakefulness=(\w+)")
    if state not in ("Awake", "Awakening"):
        adb.shell("input keyevent 26", timeout=15.0)
        time.sleep(1.5)


def running_roles(adb: dc.AdbClient) -> list[str]:
    pids = dc.discover_pids(adb)
    return [role for role in ("app", "service") if pids.get(role) is not None]


def stop_arm(
    adb: dc.AdbClient, package: str, port: int, verify_timeout: float = 5.0
) -> None:
    """Force-stop a lab package, verify it exited, and drop its adb reverse mapping.

    ``am force-stop`` must run through ``adb shell``: ``adb am ...`` invokes
    adb's own command surface and silently does nothing. Leftover processes or
    a stale reverse mapping raise instead of being ignored — an idle app keeps
    its 5 s reconnect loop alive and contaminates a later arm that reuses the
    port. The reverse removal itself is idempotent (check=False).
    """
    force_error: str | None = None
    try:
        adb_cmd(["shell", "am", "force-stop", package], timeout=15.0)
    except dc.DeviceError as error:
        # force-stop exits nonzero for an absent package (partial provisioning);
        # the verification below decides whether anything leaked.
        force_error = str(error)
    adb_cmd(["reverse", "--remove", f"tcp:{port}"], timeout=15.0, check=False)
    deadline = time.monotonic() + verify_timeout
    while running_roles(adb):
        if time.monotonic() >= deadline:
            detail = f" ({force_error})" if force_error else ""
            raise dc.DeviceError(
                f"{package} processes still running after force-stop{detail}"
            )
        time.sleep(min(0.25, max(0.01, deadline - time.monotonic())))
    if force_error and package_installed(adb, package):
        raise dc.DeviceError(f"force-stop failed for installed {package}: {force_error}")
    mapping = adb_cmd(["reverse", "--list"], timeout=15.0, check=False)
    if re.search(rf"\btcp:{port}\b", mapping):
        raise dc.DeviceError(
            f"reverse mapping for tcp:{port} still present after removal"
        )


def provision(
    adb: dc.AdbClient,
    package: str,
    apk: Path,
    port: int,
    slot: dict[str, Any] | None = None,
) -> None:
    """Fresh install + seed exactly one enabled TCP client through the app's own
    config import path (InterfaceDatabase.onCreate). No debug-only receiver.

    Guards run before any modification: ``guarded_uninstall`` enforces the
    disposable-target check and refuses any existing installation that this
    harness did not provision. After a successful install the package carries
    the harness lab marker so teardown can uninstall harness-owned data only.
    ``slot`` (when given) records each acquired resource immediately for the
    outer cleanup scope.
    """
    # Guarded: enforces disposable-target checks and refuses any existing
    # installation this harness did not provision before deleting anything.
    guarded_uninstall(adb, package)
    adb_cmd(["install", "-g", str(apk)], timeout=300.0)
    if slot is not None:
        slot["installed"] = True
    # Write the lab marker as the first data mutation after install: a partial
    # provisioning failure leaves a harness-owned, safely removable package.
    adb.run_as(f"mkdir -p files/reticulum && touch {LAB_MARKER}", timeout=15.0)
    seed = PROVISION_CONFIG.format(port=port)
    adb.run_as(
        f"sh -c \"cat > files/reticulum/config <<'EOF'\n{seed}EOF\"",
        timeout=15.0,
    )
    listing = adb.run_as("ls -l files/reticulum/config", timeout=10.0)
    if not listing.strip():
        raise dc.DeviceError("Provision config seed failed")
    restore_app_ownership(adb, package)
    ensure_screen_awake(adb)
    adb.shell(f"am start -n {package}/{ACTIVITY}", timeout=30.0)
    wait_for_skip(adb)
    time.sleep(6.0)  # identity creation + interface import settle
    # Edit the interface DB with the app stopped (verified stopped), then
    # restart the service so the applied config is exactly one TCP client.
    stop_arm(adb, package, port)
    time.sleep(2.0)
    disable_auto_interface(adb)
    ensure_screen_sleep(adb)
    adb.shell(f"am start -n {package}/{ACTIVITY}", timeout=30.0)
    # A stale forward from a previous session blocks the rebind; clear it first.
    adb_cmd(["reverse", "--remove", f"tcp:{port}"], timeout=15.0, check=False)
    adb_cmd(["reverse", "--no-rebind", f"tcp:{port}", f"tcp:{port}"], timeout=15.0)
    if slot is not None:
        slot["mapped"] = True
    time.sleep(6.0)


def ensure_screen_sleep(adb: dc.AdbClient) -> str:
    state = dc._shell_match(adb.shell("dumpsys power"), r"mWakefulness=(\w+)")
    if state not in ("Dozing", "Asleep"):
        adb.shell("input keyevent 26", timeout=15.0)
        time.sleep(1.5)
        state = dc._shell_match(adb.shell("dumpsys power"), r"mWakefulness=(\w+)")
    if state not in ("Dozing", "Asleep"):
        raise dc.DeviceError(f"Display refuses to sleep: {state}")
    return state


def _linux_comm_name(thread_name: str) -> str:
    """Return the 15-byte Linux task comm form of an ASCII thread name."""
    return thread_name.encode("ascii")[:15].decode("ascii")


def verify_arm_state(adb: dc.AdbClient, spec: dict[str, Any]) -> dict[str, Any]:
    """Packaged-build feature verification: process state, interface types,
    consent state, and consent-gated Sentry diagnostic threads. Build-side evidence
    (no upload task ran, empty DSN) is recorded by build_arms.sh from Gradle."""
    package = spec["package"]
    pids = dc.discover_pids(adb)
    if pids["app"] is None or pids["service"] is None:
        raise dc.DeviceError(f"{package}: app/service processes not found")
    # Python-flavor RNS normalizes the seeded config into files/reticulum/
    # reticulum/config; the kotlin flavor reads the seeded file directly.
    config_text = (
        adb.allow("cat files/reticulum/reticulum/config", run_as=True, timeout=15.0)
        or adb.allow("cat files/reticulum/config", run_as=True, timeout=15.0)
        or ""
    )
    interface_types = dc.parse_interface_types(config_text)
    prefs = adb.allow("cat shared_prefs/crash_data.xml", run_as=True, timeout=15.0) or ""
    consent_granted = "crash_reporting_consent\" value=\"true" in prefs
    app_pid = pids["app"]
    comm_names: set[str] = set()
    for tid in (adb.allow(f"ls /proc/{app_pid}/task", timeout=10.0) or "").split():
        comm = adb.allow(f"cat /proc/{app_pid}/task/{tid.strip()}/comm", timeout=5.0)
        if comm:
            comm_names.add(comm.strip())
    if not comm_names:
        raise dc.DeviceError(f"{package}: cannot verify diagnostics without readable app threads")
    state: dict[str, Any] = {
        "package": package,
        "pids": pids,
        "interface_types": interface_types,
        "crash_reporting_consent_granted": consent_granted,
        "sentry_flavor": spec["sentry"],
        "watchdog_thread_present": _linux_comm_name("|ANR-WatchDog|") in comm_names,
        "memory_sampler_thread_present": _linux_comm_name("columba-memory-diagnostics") in comm_names,
        "threads": sorted(comm_names)[:40],
    }
    if interface_types != ["TCPClientInterface"]:
        raise dc.DeviceError(f"{package}: expected only TCPClientInterface, got {interface_types}")
    if consent_granted:
        raise dc.DeviceError(f"{package}: consent must stay off")
    if state["watchdog_thread_present"] or state["memory_sampler_thread_present"]:
        raise dc.DeviceError(f"{package}: sentry diagnostics initialized without consent/DSN")
    return state


def measure_warmup_multiplier(adb: dc.AdbClient, warmed: int, since_epoch: float) -> float:
    """Log lines per admitted announce on the tested revision, with coverage proof.

    Phase 10 (952dcf3c3) measured one ``MessageCollector: Processing announce``
    line per event; the tested revision emits more on the python flavor (2
    receipt lines per announce: MessageCollector processes each announce twice,
    and the service process persists plus skips a replay for the same pair — see
    finding F1 in the plan-18 results), so the window receipt check calibrates
    against warmup instead of assuming 1:1.

    Each warmup announce targets a distinct synthetic peer destination, so the
    unique ``destHash`` values observed must equal ``warmed`` and every
    destination must show the same positive line count. Partial warmup coverage
    (packet loss, duplicate processing gaps) is rejected instead of being
    normalized into a permissive multiplier. Only counts survive; hashes stay in
    memory.
    """
    if warmed <= 0:
        raise dc.DeviceError(
            "Warmup admitted zero announces; cannot calibrate a receipts multiplier"
        )
    uid = dc.read_app_uid(adb)
    if uid is None:
        raise dc.DeviceError("Cannot read the package UID for log calibration")
    text = adb.allow(
        f"logcat -v epoch --uid={uid} -d -t {float(since_epoch):.6f}", timeout=30.0
    ) or ""
    if not text.strip():
        raise dc.DeviceError(
            "Warmup log read failed or returned nothing; cannot calibrate receipts"
        )
    # The warmup just finished and nothing else logged this UID, so every
    # matching line in the buffer belongs to the calibration window.
    per_destination: dict[str, int] = {}
    for line in text.splitlines():
        match = cm.ANNOUNCE_DEST_RE.search(line)
        if match:
            per_destination[match.group(1)] = per_destination.get(match.group(1), 0) + 1
    if len(per_destination) != warmed:
        raise dc.DeviceError(
            f"incomplete warmup coverage: expected {warmed} unique destinations, "
            f"observed {len(per_destination)}; refusing permissive calibration"
        )
    ratios = sorted(set(per_destination.values()))
    if len(ratios) != 1 or ratios[0] < 1:
        raise dc.DeviceError(
            f"non-uniform warmup receipt coverage per destination: {ratios}"
        )
    return float(ratios[0])


def terminate_worker(process: Any, stdin: IO[str] | None) -> list[str]:
    """Stop a host worker; tolerate an exited process or a closed input pipe."""
    problems: list[str] = []
    if process is None:
        return problems
    if process.poll() is None:
        if stdin is not None:
            try:
                stdin.write("QUIT\n")
                stdin.flush()
            except (OSError, ValueError):
                pass  # worker already exited / input pipe closed
        try:
            process.wait(timeout=30)
        except subprocess.TimeoutExpired:
            process.kill()
            try:
                process.wait(timeout=5)
            except subprocess.TimeoutExpired:
                problems.append("worker did not exit after kill")
    return problems


def spawn_worker(
    arm: str, port: int, seed: int, peers: int
) -> tuple[Any, IO[str], IO[str], int, Path]:
    # write_rns_config requires a fresh empty directory, so every worker gets
    # its own temporary configdir and teardown removes it after the worker stops.
    configdir = Path(tempfile.mkdtemp(prefix=f"columba-18-{arm}-"))
    worker_log = Path(f"/tmp/columba-18-{arm}.worker.log")
    process: Any = None
    try:
        # Open the log, launch the child, and read startup replies inside one
        # cleanup scope: a failure at any step kills the child (if launched) and
        # removes the temporary folder instead of leaving it behind.
        with worker_log.open("w") as log_handle:
            process = subprocess.Popen(
                [str(PY), str(WORKER), "--port", str(port), "--seed", str(seed),
                 "--peers", str(peers), "--configdir", str(configdir)],
                cwd=SCRIPT_DIR, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                stderr=log_handle, text=True, bufsize=1,
            )

        def read_stage(stage: str) -> dict[str, Any]:
            line = process.stdout.readline()
            if not line.strip():
                raise dc.DeviceError(f"{arm} worker exited before {stage} reply")
            return json.loads(line)
        ready = read_stage("ready")
        if not ready.get("ready"):
            raise dc.DeviceError(f"{arm} worker not ready: {ready}")
        warmed = read_stage("warmup")
        if not warmed.get("warmed"):
            raise dc.DeviceError(f"{arm} worker warmup failed: {warmed}")
    except Exception:
        # The child exists now: kill it on any startup/warmup failure so a dead
        # worker never survives while the caller's cleanup scope owns nothing.
        if process is not None:
            terminate_worker(process, process.stdin)
        shutil.rmtree(configdir, ignore_errors=True)
        raise
    return process, process.stdin, process.stdout, peers, configdir


def window_issues(
    mode: str,
    multiplier: float,
    scheduled: int,
    tx_bytes: int,
    clients: Any,
    lag: float,
    receipts: int,
    distinct: int,
    expected_distinct: int,
    reconnect_attempts: int,
) -> list[str]:
    """Comparison issues for one window, independent of logging line count.

    Receipts are calibrated lines per announce (the python flavor emits two
    lines per event while kotlin emits one), so duplicate lines are normalized
    by the warmup multiplier. Event coverage is checked separately from unique
    destination identifiers: every scheduled destination must be observed and
    total receipts must match the calibrated expectation, rejecting wholesale
    loss or duplication. Aggregate window counts cannot detect one lost
    announcement offset by a compensating duplicate on another destination.
    """
    issues: list[str] = []
    if mode != "refusal":
        if multiplier <= 0:
            raise dc.DeviceError(
                "receipt multiplier is not positive; window receipts cannot be checked"
            )
        if clients != 1 or (scheduled and tx_bytes <= 0):
            issues.append("client_or_tx_missing")
        if distinct != expected_distinct:
            issues.append(
                f"event_coverage_differs expected={expected_distinct} observed={distinct}"
            )
        expected = round(scheduled * multiplier)
        if receipts != expected:
            issues.append(f"receipt_count_differs expected={expected}")
        if lag > 0.25:
            issues.append("late_generator")
    else:
        if receipts != 0:
            issues.append("refusal_window_should_be_traffic_free")
        if reconnect_attempts == 0:
            issues.append("refusal_not_observed")
    return issues


def collect_window(
    adb: dc.AdbClient,
    stdin: IO[str],
    stdout: IO[str],
    mode: str,
    duration: int,
    repeat: int,
    port: int,
    multiplier: float = 1.0,
) -> dict[str, Any]:
    """One 120 s boundary window. Refusal drops the reverse mapping at t0."""
    dc.check_target(adb)
    initial = dc._shell_match(adb.shell("dumpsys power"), r"mWakefulness=(\w+)")
    if initial not in ("Dozing", "Asleep"):
        raise dc.DeviceError(f"Expected sleeping display, got {initial}")
    if mode != "refusal":
        stdin.write("TXB\n")
        stdin.flush()
        pre = json.loads(stdout.readline())
        if pre.get("clients") != 1:
            raise dc.DeviceError(f"Expected one client before window, got {pre}")

    t0 = time.monotonic()
    start = dc.collect_snapshot(adb)
    if mode == "refusal":
        # Refusal: remove the forward first (device-side connects are refused),
        # then cut the established connection server-side so the app starts
        # reconnecting inside the window against the dead port.
        adb_cmd(["reverse", "--remove", f"tcp:{port}"], timeout=15.0)
        stdin.write("DROP\n")
        stdin.flush()
        dropped = json.loads(stdout.readline())
        if not dropped.get("dropped"):
            raise dc.DeviceError(f"DROP cut no client socket: {dropped}")
        worker_reply: dict[str, Any] = {
            "tx_bytes": 0, "clients": None, "scheduled": 0, "offsets_s": [],
            "expected_distinct": 0, "max_generator_lag_s": 0.0,
        }
    else:
        stdin.write(f"GO {mode} {duration}\n")
        stdin.flush()
        worker_reply: dict[str, Any] | None = None

    time.sleep(max(0.0, t0 + duration - time.monotonic()))
    end = dc.collect_snapshot(adb)
    if mode == "refusal":
        adb_cmd(["reverse", "--no-rebind", f"tcp:{port}", f"tcp:{port}"], timeout=15.0)
        # Wait for the app to reconnect so the next window starts connected.
        deadline = time.monotonic() + 60.0
        probe: dict[str, Any] = {}
        while time.monotonic() < deadline:
            stdin.write("TXB\n")
            stdin.flush()
            probe = json.loads(stdout.readline())
            if probe.get("clients") == 1:
                break
            time.sleep(1.0)
        if probe.get("clients") != 1:
            raise dc.DeviceError(f"App did not reconnect after refusal: {probe}")

    screen = dc._shell_match(adb.shell("dumpsys power"), r"mWakefulness=(\w+)")
    if screen != initial:
        raise dc.DeviceError("Display state changed inside the window")
    logs = dc.collect_log_window(adb, start["uid"], start["epoch_s"], end["epoch_s"])
    # Severity/byte/GC counts come from the same bounded in-window stream the
    # marker counts came from — computed inside the collector so the raw text
    # is never persisted or exported, and never from an unbounded re-read
    # that would fold post-window recovery logs into the measured window.
    log_shape = logs.get("log_shape") or {}

    if worker_reply is None:
        # Read the GO reply (worker finishes near the window end).
        worker_reply = json.loads(stdout.readline())

    interval = dc.compute_interval(start, end, logs)
    interval["snapshot_skew_s"] = max(start["snapshot_skew_s"], end["snapshot_skew_s"])
    dc.check_window(interval, duration)

    tx_bytes = worker_reply.get("tx_bytes", 0)
    clients = worker_reply.get("clients", 0)
    scheduled = worker_reply.get("scheduled", 0)
    offsets = worker_reply.get("offsets_s", [])
    lag = worker_reply.get("max_generator_lag_s", 0.0)
    receipts = logs["counts"].get("incoming_processing", 0)
    distinct = logs["counts"].get("distinct_announce_destinations", 0)
    issues = window_issues(
        mode, multiplier, scheduled, tx_bytes, clients, lag, receipts,
        distinct, worker_reply.get("expected_distinct", 0),
        logs["counts"].get("reconnect_attempts", 0),
    )
    return dict(
        mode=mode, repeat=repeat, start=start, end=end, logs=logs, log_shape=log_shape,
        interval=interval, requested_duration_s=duration, tx_bytes=tx_bytes,
        scheduled=scheduled, actual_offsets_s=offsets, max_generator_lag_s=lag,
        display_start=initial, display_end=screen, comparison_issues=issues,
    )


def teardown_slot(slot: dict[str, Any]) -> list[str]:
    """Release one arm's acquired resources inside the cleanup scope.

    Returns cleanup problems instead of raising so teardown never masks the run
    outcome. Slot flags record each resource immediately after acquisition: a
    target rejected by the disposable guard leaves the emulator untouched — no
    force-stop, uninstall or reverse removal happen on a foreign installation.
    """
    problems: list[str] = []
    problems.extend(terminate_worker(slot.get("process"), slot.get("stdin")))
    configdir = slot.get("configdir")
    if configdir:
        shutil.rmtree(configdir, ignore_errors=True)
    adb = slot.get("adb")
    package = slot.get("package", "")
    port = slot.get("port", 0)
    if slot.get("installed") or slot.get("mapped"):
        try:
            stop_arm(adb, package, port)
        except Exception as error:  # noqa: BLE001
            problems.append(f"stop_arm {package}: {error}")
    if slot.get("installed") and not slot.get("provisioned"):
        # Provisioning failed after install: remove the harness-owned partial
        # environment. The guard refuses foreign data and is recorded as a
        # problem without modifying anything.
        try:
            guarded_uninstall(adb, package)
        except Exception as error:  # noqa: BLE001
            problems.append(f"guarded_uninstall {package}: {error}")
    return problems


def run_passes(
    arm: str,
    spec: dict[str, Any],
    apk_dir: Path,
    port: int,
    passes: int,
    workloads: list[str],
    args: argparse.Namespace,
    out: Path,
    index_entries: list[dict[str, Any]] | None = None,
) -> tuple[bool, dict[str, Any], bool]:
    """Run one arm's windows and tear down its slot.

    The third result reports whether this run provisioned the package; a
    rejected foreign installation returns False so the caller never registers
    it for force-stop or uninstall cleanup.
    """
    adb = build_adb(spec["package"], ADB_SERIAL)
    slot: dict[str, Any] = {
        "adb": adb,
        "package": spec["package"],
        "port": port,
        "process": None,
        "stdin": None,
        "stdout": None,
        "configdir": None,
        "installed": False,
        "mapped": False,
        "provisioned": False,
    }
    valid = True
    state: dict[str, Any] = {}
    try:
        provision(adb, spec["package"], apk_dir / spec["apk"], port, slot)
        slot["provisioned"] = True
        ensure_screen_sleep(adb)
        state = verify_arm_state(adb, spec)
        warmup_start_epoch = dc.read_device_epoch(adb) or time.time()
        process, stdin, stdout, warmed, configdir = spawn_worker(
            arm, port, args.seed, args.peers)
        slot.update(process=process, stdin=stdin, stdout=stdout, configdir=configdir)
        multiplier = measure_warmup_multiplier(adb, warmed, warmup_start_epoch)
        metadata = dc.collect_metadata(adb)
        metadata.update(arm=arm, port=port, worker_state=state, receipts_per_event=multiplier)
        (out / f"metadata-{arm}.json").write_text(json.dumps(metadata, indent=2))
        for repeat in range(1, passes + 1):
            order = workloads if repeat % 2 == 1 else list(reversed(workloads))
            for mode in order:
                print(f"pass {repeat}: {arm} / {mode}", flush=True)
                path = out / f"{arm}-{mode}-{repeat}.json"
                try:
                    row = collect_window(adb, stdin, stdout, mode, args.duration, repeat,
                                         port, multiplier)
                    window_valid = row["interval"]["valid"] and not row["comparison_issues"]
                    path.write_text(json.dumps(row, indent=2))
                    print(f"  {path.name} interval={row['interval']['status']} "
                          f"issues={row['comparison_issues']}", flush=True)
                except (dc.DeviceError, OSError, json.JSONDecodeError, ValueError) as error:
                    window_valid = False
                    path.write_text(json.dumps({"error": str(error)}, indent=2))
                    print(f"  {path.name} WINDOW ERROR: {error}", flush=True)
                valid &= window_valid
                if index_entries is not None:
                    index_entries.append({"arm": arm, "mode": mode, "repeat": repeat,
                                          "path": path.name})
    except (dc.DeviceError, OSError, json.JSONDecodeError, ValueError) as error:
        valid = False
        print(f"{arm} ARM ERROR: {error}", flush=True)
    finally:
        problems = teardown_slot(slot)
        if problems:
            valid = False
            print(f"{arm} cleanup: {problems}", flush=True)
    return valid, state, bool(slot["provisioned"])


def main() -> int:
    global ADB_SERIAL, ALLOW_DESTRUCTIVE_PROVISION
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--apk-dir", type=Path, required=True,
                        help="directory holding the pre-built dev-signed arm APKs")
    parser.add_argument("--serial", required=True,
                        help="explicit emulator serial (for example emulator-5554)")
    parser.add_argument("--allow-destructive-provisioning", action="store_true",
                        help="required opt-in: provisioning uninstalls harness-labelled arm packages")
    parser.add_argument("--arms", default="noSentry-python-debug,noSentry-python-release,"
                        "sentry-python-release,noSentry-kotlin-release")
    parser.add_argument("--workloads", default=",".join(WORKLOADS))
    parser.add_argument("--duration", type=int, default=120)
    parser.add_argument("--passes", type=int, default=3)
    parser.add_argument("--seed", type=int, default=20261221)
    parser.add_argument("--peers", type=int, default=48)
    args = parser.parse_args()
    if not args.allow_destructive_provisioning:
        parser.error(
            "provisioning uninstalls lab packages and replaces app data on the "
            "target; pass --allow-destructive-provisioning to opt in"
        )
    ADB_SERIAL = args.serial
    ALLOW_DESTRUCTIVE_PROVISION = True
    # Workers inherit sys.executable: refuse a system interpreter before any
    # provisioning so no arm starts against an incomplete environment.
    require_profile_interpreter(PY)
    if args.duration < 20 or args.passes < 1:
        parser.error("Use at least 20 seconds and one pass")
    arm_names = [a for a in args.arms.split(",") if a]
    for name in arm_names:
        if name not in ARMS:
            parser.error(f"Unknown arm {name}; known: {', '.join(ARMS)}")
    workloads = [w for w in args.workloads.split(",") if w]
    for name in workloads:
        if name not in WORKLOADS:
            parser.error(f"Unknown workload {name}")
    apk_dir = args.apk_dir
    for name in arm_names:
        if not (apk_dir / ARMS[name]["apk"]).exists():
            parser.error(f"Missing APK for arm {name}: {apk_dir / ARMS[name]['apk']}")
    args.out.mkdir(parents=True, exist_ok=False)
    index_entries: list[dict[str, Any]] = []

    interleaved = [a for a in arm_names if a in INTERLEAVED_PORTS]
    sequential = [a for a in arm_names if a not in INTERLEAVED_PORTS]
    valid = True
    states: dict[str, Any] = {}
    arm_errors: list[str] = []

    # Phase I: interleaved side-by-side arms, alternating across passes. One
    # outer cleanup scope owns every slot from the moment it is created.
    session_slots: dict[str, dict[str, Any]] = {}
    try:
        for arm in interleaved:
            spec = ARMS[arm]
            port = INTERLEAVED_PORTS[arm]
            adb = build_adb(spec["package"], ADB_SERIAL)
            slot: dict[str, Any] = {
                "adb": adb, "package": spec["package"], "port": port,
                "process": None, "stdin": None, "stdout": None, "configdir": None,
                "installed": False, "mapped": False, "provisioned": False,
                "multiplier": None,
            }
            session_slots[arm] = slot
            provision(adb, spec["package"], apk_dir / spec["apk"], port, slot)
            slot["provisioned"] = True
            ensure_screen_sleep(adb)
            state = verify_arm_state(adb, spec)
            warmup_start_epoch = dc.read_device_epoch(adb) or time.time()
            process, stdin, stdout, warmed, configdir = spawn_worker(
                arm, port, args.seed, args.peers)
            slot.update(process=process, stdin=stdin, stdout=stdout,
                        configdir=configdir)
            multiplier = measure_warmup_multiplier(adb, warmed, warmup_start_epoch)
            metadata = dc.collect_metadata(adb)
            metadata.update(arm=arm, port=port, worker_state=state,
                            receipts_per_event=multiplier)
            (args.out / f"metadata-{arm}.json").write_text(json.dumps(metadata, indent=2))
            slot["multiplier"] = multiplier
            states[arm] = state

        for repeat in range(1, args.passes + 1):
            if not interleaved:
                continue
            # Alternate arm order across passes; rotate workload order too.
            arm_order = interleaved if repeat % 2 == 1 else list(reversed(interleaved))
            workload_order = workloads if repeat % 2 == 1 else list(reversed(workloads))
            for w_index, mode in enumerate(workload_order):
                for arm in arm_order[w_index % len(arm_order):] + arm_order[:w_index % len(arm_order)]:
                    slot = session_slots[arm]
                    port = INTERLEAVED_PORTS[arm]
                    print(f"pass {repeat}: {arm} / {mode}", flush=True)
                    path = args.out / f"{arm}-{mode}-{repeat}.json"
                    try:
                        row = collect_window(slot["adb"], slot["stdin"], slot["stdout"],
                                             mode, args.duration, repeat, port,
                                             slot["multiplier"])
                        window_valid = row["interval"]["valid"] and not row["comparison_issues"]
                        path.write_text(json.dumps(row, indent=2))
                        print(f"  {path.name} interval={row['interval']['status']} "
                              f"issues={row['comparison_issues']}", flush=True)
                    except (dc.DeviceError, OSError, json.JSONDecodeError, ValueError) as error:
                        window_valid = False
                        path.write_text(json.dumps({"error": str(error)}, indent=2))
                        print(f"  {path.name} WINDOW ERROR: {error}", flush=True)
                    valid &= window_valid
                    index_entries.append({"arm": arm, "mode": mode, "repeat": repeat,
                                          "path": path.name})
    except (dc.DeviceError, OSError, json.JSONDecodeError, ValueError) as error:
        valid = False
        arm_errors.append(f"interleaved: {error}")
        print(f"interleaved ARM ERROR: {error}", flush=True)
    finally:
        for arm, slot in session_slots.items():
            problems = teardown_slot(slot)
            if problems:
                valid = False
                print(f"{arm} cleanup: {problems}", flush=True)

    # Phase II: sequential arms (the sentry arm collides with the release slot).
    provisioned: list[tuple[str, int]] = [
        (ARMS[arm]["package"], INTERLEAVED_PORTS[arm])
        for arm in interleaved if session_slots.get(arm, {}).get("provisioned")
    ]
    try:
        for index, arm in enumerate(sequential):
            spec = ARMS[arm]
            port = _SEQUENTIAL_PORT_BASE + index
            try:
                if arm == "sentry-python-release":
                    # Free the shared application-ID slot through the guarded
                    # uninstall: target verification and the lab marker guard
                    # run before any modification.
                    release_package = ARMS["noSentry-python-release"]["package"]
                    guarded_uninstall(build_adb(release_package, ADB_SERIAL), release_package)
                # A sequential arm may claim a port another still-installed arm
                # reconnect-loops against: stop and verify every previous arm
                # (process exited, reverse mapping removed) before provisioning.
                for package, prev_port in provisioned:
                    stop_arm(build_adb(package, ADB_SERIAL), package, prev_port)
            except (dc.DeviceError, OSError) as error:
                valid = False
                arm_errors.append(f"{arm}: {error}")
                print(f"{arm} PRECHECK ERROR: {error}", flush=True)
                # Remaining sequential arms would reuse ports of unstopped
                # processes; abort instead of contaminating measurements.
                break
            arm_valid, state, acquired = run_passes(arm, spec, apk_dir, port,
                                                   args.passes, workloads, args,
                                                   args.out, index_entries)
            states[arm] = state
            valid &= arm_valid
            if acquired:
                provisioned.append((spec["package"], port))
    finally:
        for package, port in provisioned:
            try:
                stop_arm(build_adb(package, ADB_SERIAL), package, port)
            except Exception as error:  # noqa: BLE001 — teardown must not mask the result
                valid = False
                print(f"cleanup {package}: {error}", flush=True)

    (args.out / "index.json").write_text(json.dumps({
        "arms": arm_names, "workloads": workloads, "passes": args.passes,
        "duration_s": args.duration, "seed": args.seed, "valid": valid,
        "serial": args.serial, "arm_errors": arm_errors,
        "arm_states": states,
        "results": index_entries,
    }, indent=2))
    return 0 if valid else 1


if __name__ == "__main__":
    raise SystemExit(main())
