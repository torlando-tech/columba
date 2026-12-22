# Measuring announce processing over USB

Use these host tools to compare debug builds against the same private synthetic
workload. No production probe or Android permission is required. Keep captures
outside the repository. Only use a disposable debug install with a synthetic
identity. Disconnect public networking during provisioning and the experiment.

## Fast regression check

    python3 -m unittest discover -s scripts/diagnostics/python-profiling
    ./gradlew :app:testNoSentryPythonBackendDebugUnitTest --tests '*AnnounceQueryBudgetTest'

CI runs the parser and schedule tests. Two integration tests require the pinned
libraries. The Kotlin app shards run the Room test. Repeat the command above with
:app:testNoSentryKotlinBackendDebugUnitTest to verify both flavors locally.
It exercises the production service write path with a named propagation
peer. The ceilings are 15 new, 19 known, 5 replay. These include Room result
queries. The test excludes transaction callbacks, verification reads and
asynchronous invalidation. Tighten ceilings when optimizing the path. Investigate
a regression by comparing the grouped query templates in the assertion failure.

Android dbinfo reports pool counter deltas. They include additional platform
work and cannot be compared directly with Room request budgets. SQL execution
time, process CPU and writes measure different resources. None measures energy.

## Prepare the host

Use a dedicated virtual environment, Python 3.11+, Git, adb and one USB device.
Setup installs the fork revisions from rns-backend-py/build.gradle.kts. Use an
empty environment path if a pin changes. The generator binds only 127.0.0.1.
An explicit --config-dir must be empty and is left intact after the run.

    tools=scripts/diagnostics/python-profiling
    "$tools/setup_env.sh"
    py="$HOME/.cache/columba-profiling-venv/bin/python"
    "$py" -m unittest discover -s "$tools"

## Synchronized experiment

Use this path for matched windows. The standalone generator and passive collector
have independent clocks. Starting them in separate shells does not align them.

1. Use a temporary checkout of the desired commit. In that checkout only, change
   the debug `applicationIdSuffix` in `app/build.gradle.kts` from `.debug` to
   `.cpulab.debug`. Keep the namespace unchanged. Record the commit and APK hash.
   Build `:app:assembleNoSentryPythonBackendDebug`, verify the resulting ID
   with aapt, and install the matching ABI as a new package on Android user 0.
   The collector checks the foreground Android user and both process owners.
   Secondary users are unsupported. Keep the existing app and its data intact.
2. Use one USB device. Reserve a reverse mapping to a host loopback port.
   Configure only the lab app. The example uses Columba's existing debug receiver.
   Wait for each asynchronous change to appear in the lab UID's COLUMBA_TEST
   log before continuing. A cold background broadcast may save settings but
   be unable to restart a foreground service. Verify the saved configuration
   before launching. The initial defaults may include public interfaces, so
   provision in an isolated network if any external connection is unacceptable.

```sh
adb reverse --no-rebind tcp:47555 tcp:47555
lab=network.columba.app.cpulab.debug
receiver=$lab/network.columba.app.test.TestReceiver
adb shell am broadcast -n "$receiver" -a network.columba.test.DISABLE_ALL_INTERFACES
adb shell am broadcast -n "$receiver" -a network.columba.test.ADD_TCP_CLIENT \
    --es name Phase10 --es host 127.0.0.1 --es port 47555
adb shell am broadcast -n "$receiver" -a network.columba.test.LIST_INTERFACES
# Continue only with the sole enabled Phase10 TCP client.
adb shell am force-stop "$lab"
adb shell am start -n "$lab/network.columba.app.MainActivity"
# Wait for the Python backend to start.
adb shell am broadcast -n "$receiver" -a network.columba.test.ONBOARD
```

3. For a first run, launch `"$py" "$tools/private_workload.py" --arm steady --duration 20` with `--listen-ip 127.0.0.1`
   on port 47555 for a short positive control. Verify `LIVE_STATE` reports the
   one online lab interface and check for fresh MessageCollector receipts.
   Let the generator exit. Background the app and turn the display off. Keep
   the USB cable connected. Run from the repository root with a new output path.

```sh
py="$HOME/.cache/columba-profiling-venv/bin/python"
tools=scripts/diagnostics/python-profiling
"$py" "$tools/lab_matrix.py" --duration 120 --repeats 3 --out /tmp/phase10-series
"$py" "$tools/summarize_matrix.py" /tmp/phase10-series > /tmp/phase10-summary.json
```

4. The runner uses one continuous private connection, warms 48 synthetic peers,
   then rotates quiet, steady and bursty windows. It keeps the same store and
   caches across windows. This measures a warm session with a growing ledger.
   It is unsuitable for comparing cold starts or exact reset-to-reset costs.
   The 120-second windows contain 0, 144 and 144 sends. Active schedules are
   compressed into seconds 2–116 for boundary and drain margins. Android's
   Dozing wakefulness (including ambient display) is accepted as screen-off.
   This does not establish deep device idle. Keep charging and app state stable.
5. The summary excludes invalid windows, changed display state, missed sends,
   receipt count differences and excessive scheduling lag. It subtracts the
   same round's quiet rate before normalizing by observed app receipts. Matching
   counts cannot prove packet-level delivery. Look at per-window markers as
   well as medians and ranges. Keep raw JSON local. It can contain host paths,
   device metadata, foreground activity names and wake lock tags.
6. Run thread sampling separately. A synchronized 120-second steady pass uses
   the same warmup, seed and sender with a one-second sampling cadence.
   It returns a nonzero status if either attribution or the workload is
   incomplete. Inspect `threads.json` for the measured cadence, top workers,
   missing coverage and process/thread discrepancies. Do not merge the
   sampled process totals into the main comparison.

```sh
"$py" "$tools/lab_matrix.py" --thread-pass steady --duration 120 --out /tmp/phase10-threads
```

7. After all tests, stop only the disposable
   lab package and remove only the reverse mapping created for this session.
   Avoid leaving the test client retrying after the lab server stops.

    adb shell am force-stop "$lab"
    adb reverse --remove tcp:47555

## Interpreting failures

Use device_collect.py --help for passive snapshots and thread_cpu.py --help
for independent thread samples. The matrix checks display state at the
boundaries. Confirm the screen stayed off and the lab interface remained the
only enabled client throughout. Check log retention, both PIDs and UID, timing
skew, the expected schedule, receipts and recovery markers before comparing
rounds. A missing metric is unavailable. Repeat incomplete rounds. A quiet
window with unexpected receipts cannot provide a control. A fresh packet for
a known peer is different from an exact replay. The automated USB matrix
measures warm traffic, while the Room test controls exact replay.

## Plan 18 variant arms (debug vs release vs sentry vs kotlin)

`build_arms.sh` builds and dev-signs the four packaged arms (A1 noSentry Python
debug, A2 noSentry Python release-like, A3 sentry Python release-like with
consent off and uploads disabled, A4 noSentry Kotlin release-like), asserts the
egress guards (credentials unset, no mapping/symbol upload task runs, empty
DSN), and records `/tmp/columba-18-arms/manifest.json` (sha256, package,
versionName per arm).

`variant_matrix.py` requires the profiling venv interpreter — workers inherit
`sys.executable`, so the launcher refuses a system interpreter lacking the
pinned `rns`/`lxmf` distributions before provisioning. It provisions each arm
through the app's own config-import path (seeded one-TCP-client
`files/reticulum/config`, onboarding Skip tap, root-sqlite AutoInterface
disable), spawns one host-side worker per arm (`workload_worker.py`, 48-peer
fixture, seed 20261221), and runs the phase-10 quiet/steady/bursty windows plus
a refusal window — the runner removes the adb reverse mapping and sends `DROP`
so the app reconnects against a refused port inside the window. A1/A2 run
interleaved side-by-side (distinct application IDs, alternating pass order,
rotating workload order); A3 and A4 run sequentially after freeing the shared
application-ID slot through the same guarded uninstall.

Target protection: every adb call carries an explicitly selected emulator serial
(`--serial`), and destructive provisioning requires the explicit
`--allow-destructive-provisioning` opt-in; `require_disposable_target` also
checks `ro.kernel.qemu=1` and `ro.build.type=userdebug`. Every uninstall path,
including the Sentry-arm precheck, runs that check inside `guarded_uninstall`
before any delete. After install the harness writes
`files/reticulum/.columba-18-lab-marker`; `guarded_uninstall` also refuses any
installed package without that marker, so an ordinary populated emulator is
rejected without modification. Cleanup owns
each resource in an outer scope from acquisition: `stop_arm` runs
`adb shell am force-stop`, verifies the app/service processes exited and the
reverse mapping is gone (`adb reverse --list`), and tolerates a worker that
already exited or closed its input pipe.

Receipt calibration is coverage-enforced at warmup: each admitted announce
targets a distinct synthetic peer destination, so the unique `destHash` values
observed must equal the admitted count and every destination must show the same
positive line count. Windows check aggregate event coverage independently of
logging statements (`distinct_announce_destinations == expected_distinct` and
total receipts against the calibrated expectation), rejecting wholesale loss
and coverage gaps. These aggregate window checks cannot detect one lost
announcement offset by a compensating duplicate on another destination, so they
do not prove packet-level delivery. Measured at this revision: 2 receipt lines
per announce on the python arms (duplicate event processing at the bridge — see
finding F1 in `docs/battery-plans/18-diagnostics-results.md`), 1 on the kotlin arm;
`receipts_per_event` is recorded in `metadata-<arm>.json` and cost per announce
is normalized by it.

```sh
tools=scripts/diagnostics/python-profiling
py="$HOME/.cache/columba-profiling-venv/bin/python"
"$py" "$tools/variant_matrix.py" \
  --serial emulator-5554 --allow-destructive-provisioning \
  --out /tmp/columba-18-run --apk-dir /tmp/columba-18-arms \
  --arms noSentry-python-debug,noSentry-python-release,sentry-python-release,noSentry-kotlin-release \
  --passes 3 --duration 120
"$py" "$tools/summarize_variant_matrix.py" \
  /tmp/columba-18-run --csv /tmp/columba-18-run/summary.csv
"$py" -m unittest discover -s "$tools"
```

The measured results are recorded in `docs/battery-plans/18-diagnostics-results.md`
(committed alongside the harness). Limitations: emulator (userdebug, root shell)
rather than the lab phone, so absolute levels are not phone-representative
(arm-to-arm deltas are); no per-thread or allocation sampling inside the
windows; raw log text is never persisted — severity/byte counts only.
`device_collect.py` root-mode support is off by default so phase-10 behavior
and tests are unchanged.
