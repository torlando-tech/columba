# 18 · Results — separating debug overhead from production battery costs

**Status.** Harness delivered, all four arms measured, findings recorded. **No production logging change**: the release-like arm already removes the measured debug gap, the sentry arm is indistinguishable from the noSentry release arm, and the one attributable per-event excess (double announce processing in the Python flavor) is **not debug-specific** — it reproduces identically in the release arm, so a debug-gated logging rewrite would not remove it. Per `docs/battery-plans/18-diagnostics.md`: "If the release-like build already removes the measured work or results fall inside noise, deliver the harness and findings."

Everything here was measured on the emulator (`columba_api36`, Android 16, userdebug, `adb root`), 3 passes × 4 workloads × 120 s per arm, all 48 windows valid (`interval=ok`, `issues=[]`). Arm APKs were built from the worktree based on `4843b2ce8`; phase-10 baseline `952dcf3c3`. For submission the harness branch is rebased onto latest main `8fb17cd39` and the shared phase-10 scripts are taken from PR #1625 (`ci/announce-diagnostics` @ `93e793282`), retaining its corrected infrastructure (app+service fallback storage errors, sanitized DB pool labels, invalid-metric handling, burst-schedule rejection, pinned-commit setup check) plus only the Phase 18 additions. Measured APK binaries are unchanged, so the results table below remains valid for those binaries; later app commits (for example PR #1633's service announce-persistence work) are outside this measurement.

## Variant manifest

All arms built locally with `scripts/diagnostics/python-profiling/build_arms.sh` (dev-signed, release-like optimization settings for the release arms, no mapping/symbol upload):

| Arm | Package | versionName | sha256 (16) |
|---|---|---|---|
| A1 noSentry Python debug | `network.columba.app.debug` | 2.4.15.0025-dev-debug | `cc2e5cb2a387bd26` |
| A2 noSentry Python release | `network.columba.app` | 2.4.15.0025-dev | `643291b7d6001af9` |
| A3 sentry Python release, consent off, uploads disabled | `network.columba.app` | 2.4.15.0025-dev | `b45aa0890e70dc97` |
| A4 noSentry Kotlin release | `network.columba.app.kt` | 2.4.15.0025-dev-kt | `b06e5ce6a043a225` |

Egress hygiene: build ran with `SENTRY_AUTH_TOKEN`, `KEYSTORE_FILE/PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` unset; `uploadSentryProguardMappingsSentryPythonBackendRelease` excluded with `-x` (verified: `won't be executed` ×4 on `--info`); no live DSN; no external ingestion; A3 runs with crash consent never granted and an empty DSN. The Sentry Gradle plugin still performs a configuration-phase `sentry-cli info` → 401 rejected with token unset (no data uploaded; evidence in the build log) — recorded as finding F4.

## Workload commands

```
# Build + sign all four arms (one-time, ~40 min)
scripts/diagnostics/python-profiling/build_arms.sh

# Run with the profiling venv interpreter (workers inherit sys.executable;
# the launcher refuses a system interpreter lacking the pinned rns/lxmf dists),
# an explicit emulator serial and the destructive-provisioning opt-in:
tools=scripts/diagnostics/python-profiling
py="$HOME/.cache/columba-profiling-venv/bin/python"

# A1 + A2 interleaved side-by-side (alternating pass order, rotating workload order),
# then A3 then A4 sequentially (A3 shares A2's application ID):
"$py" "$tools/variant_matrix.py" \
  --serial emulator-5554 --allow-destructive-provisioning \
  --out /tmp/columba-18-run --apk-dir /tmp/columba-18-arms \
  --arms noSentry-python-debug,noSentry-python-release,sentry-python-release,noSentry-kotlin-release \
  --passes 3 --duration 120

# Aggregate (medians/ranges per arm × workload, CSV):
"$py" "$tools/summarize_variant_matrix.py" /tmp/columba-18-run \
  --csv /tmp/columba-18-run/summary.csv
```

Host-side generator: one private RNS worker per arm (`workload_worker.py`) on ports 47555/47556/47557, 48-peer synthetic fixture (seed 20261221), single `TCPClientInterface` seeded through the app's own config-import path (no debug-only receivers, works for all flavors). Workloads: quiet, steady (144 events / 120 s), bursty (same mean), refusal (connection dropped + device port refusing inside the window).

## Aggregate table

Medians over n=3 windows; `low`–`high` ranges are in `/tmp/columba-18-run/summary.json` and `summary.csv`. CPU is boundary `/proc/PID/stat` deltas with real CLK_TCK; SQL is Room `dumpsys dbinfo` pool deltas; log accounting is UID-filtered bounded windows counted locally (raw text never persisted).

| Arm × workload | CPU s/min | s/announce | s/receipt | service CPU s/min | receipts/events | log lines |
|---|---|---|---|---|---|---|
| A1 debug / steady | 1.99 | 0.0276 | 0.0138 | 1.15 | 288/144 (2×) | 1299 |
| A2 release / steady | 1.07 | 0.0149 | 0.0074 | 0.685 | 288/144 (2×) | 1301 |
| A3 sentry / steady | 1.03 | 0.0144 | 0.0072 | 0.650 | 288/144 (2×) | 1300 |
| A4 kotlin / steady | 0.95 | 0.0131 | 0.0131 | 0.655 | 144/144 (1×) | 1298 |
| A1 debug / bursty | 2.03 | 0.0282 | 0.0141 | 1.17 | 2× | 1296 |
| A2 release / bursty | 1.09 | 0.0151 | 0.0075 | 0.685 | 2× | 1306 |
| A3 sentry / bursty | 1.03 | 0.0142 | 0.0071 | 0.630 | 2× | 1300 |
| A4 kotlin / bursty | 0.90 | 0.0125 | 0.0125 | 0.625 | 1× | 1300 |
| A1–A4 / quiet | 0.085–0.13 | — | — | 0.07–0.115 | 0 | 0–1 |
| A1–A4 / refusal | 0.06–0.14 | — | — | 0.055–0.135 | 0 | 9–77 |

The CPU columns are rates: `CPU s/min` and `service CPU s/min` are boundary-delta CPU seconds per minute. For the 120 s windows, the window CPU total is approximately 2× that rate (3.98 s for A1 steady, 2.14 s for A2, 2.07 s for A3, 1.89 s for A4). `s/announce` divides that **window CPU total** by the warmup-calibrated announce count (receipt lines ÷ `receipts_per_event`); `s/receipt` divides the window CPU total by raw receipt log lines — the 2× python arms halve under the raw division, so `s/announce` is the comparable figure. Quiet-subtracted steady medians (steady − matching quiet window per repeat): A1 1.87, A2 0.99, A3 0.94, A4 0.89 s/min.

Not measured (marked missing): per-thread CPU inside the windows (single-pass design; phase-10 `thread_cpu.py` needs a separate pass), allocations on release arms (the `dumpsys meminfo` allocation counters are debug-arm only), GC log lines (absent in release arms, as expected).

## Findings

- **F1 — Python flavor processes every announce twice, in release too.** The harness calibrates a per-arm receipts multiplier at warmup (`receipts_per_event` in `metadata-<arm>.json`): A1/A2/A3 measure **2.0 log lines per event**, A4 (kotlin) measures 1.0. The duplication reproduces in the **release** arm, so it is a production cost of the python backend, not a debug artifact — and each duplicate pair also posts the announce notification twice ("Posted notification for announce" ×2 per announce). The service process receives the same announce twice as well (one "Service persisted announce" + one "Ignoring replayed announce packet" per event), so the dedupe layer absorbs the second copy but both copies still reach the collector and notifier.
  Commit archaeology over `952dcf3c3..4843b2ce8` found **no introducing commit**: the log line has one source (`MessageCollector.kt:303`), the collector subscribes once behind the `isStarted` guard (`MessageCollector.kt:137-141`, `@Singleton`), the native backend's single-handler/single-emit path is unchanged across the range (kotlin arm measures 1.0), the only announce-surface commit in range (`82bc7ab41`) is a pure hex-codec refactor, and `rns-ipc` has zero range commits. Phase 10 measured 1:1 at `952dcf3c3`, so the duplication predates or sits outside that range's announce-delivery modules. The later root-cause investigation disproved the plan-14 IPC re-delivery inference: `event_bridge.register_callbacks()` built fresh `_AnnounceHandler` instances on each `RnsCore.initialize()` and appended them to `RNS.Transport.announce_handlers`, which dedupes only by instance identity. The service self-init racing the UI init therefore left two handlers per aspect, dispatching each announce twice (both copies share the announce packet hash). PR #1638 fixes it by reusing/re-registering the tracked handler batch and retiring stale instances; the kotlin backend was unaffected because it returns on a coincident initialize without re-registering.
- **F2 — Debug-vs-release gap is the debug build's own instrumentation.** A1 steady CPU rate is 1.99 s/min (3.98 s per 120 s window) vs A2's 1.07 s/min (2.14 s per window) (−46%), and quiet 0.13 vs 0.10 s/min. The gap's carriers are compile-time debug gates (StrictMode penalty-log, LeakCanary, coverage instrumentation, memory profiling), all absent in the release arm — the release-like build already removes the measured work, so no logging change is justified by this gap.
- **F3 — Sentry arm adds no measurable CPU in the tested consent state.** A3 vs A2: 1.03 vs 1.07 s/min steady (A3 nominally *lower*, within the n=3 spread), 0.095 vs 0.10 s/min quiet. The packaged-but-unconsented SDK does not move the measured counters; treat that as "no measured cost", not "no cost" (CPU ≠ energy; no battery percentages inferred).
- **F4 — Post-QUIT reconnect loop + socket churn.** After the generator exits, the python flavor's TCP client reconnects every 5 s indefinitely (`RECONNECT_WAIT = 5`, no max tries), each cycle leaking one socket fd and logging a ResourceWarning + an audit-denied ioctl. This is the same mechanism the refusal workload measures (≈8 reconnect attempts per 120 s window, `reconnect_attempts` marker, ~0.01 s/cycle CPU) and matches plan 09's retry-policy domain.
- **F5 — SELinux `ioctl` audit spam at ~4 Hz.** In the debug arm's `:reticulum` process, a `DefaultDispatch[er]` thread opens `/proc/<pid>/status` with a TCGETS ioctl every ~250 ms → one `avc: denied { ioctl }` log line each time (`scontext == tcontext` untrusted_app). Component: **the vendored Reticulum Python library**, not Columba code — the only `/proc` reader in the python stack is `RNS/Transport.py` `_proc_status_kb` (reads `VmRSS` from `/proc/self/status`, called by `trim_heap()`/`_trim_due()`), and the ~250 ms cadence matches the RNS jobloop's `job_interval = 0.250`. It ships in the **release** pip dirs too, so the polling and the policy denial are production behavior (the denial applies to the `untrusted_app` domain regardless of build type), while the audit-log *spam* visibility is largely a userdebug-emulator artifact. The read is tiny (one procfs read per trim check) and zero occurrences appear inside the 48 measured windows; `[INFERENCE]` on the exact per-tick call (the code read shows the `/proc` read gated behind a 60 s trim floor, not literally every tick) and on production AVC-log verbosity.
- **F6 — Sentry plugin config-phase egress attempt.** With credentials unset, the plugin still runs `sentry-cli info` (401, rejected, no data) and includes the mapping-upload task in the assemble graph until excluded with `-x`. build_arms.sh asserts both.

## Deviations from the plan

- A1/A2 run **interleaved side-by-side** (distinct application IDs, separate ports, alternating pass order, rotating workload order) instead of one-arm-at-a-time; A3/A4 run sequentially after freeing the shared application-ID slot. Documented per-window in `index.json`.
- Fresh state per arm comes from a full reinstall + seed + skip-onboarding + root-sqlite AutoInterface disable; windows within an arm share that session (matches phase 10's ledger semantics).
- The refusal workload removes the adb reverse mapping **and** drops the accepted connection server-side (`DROP`): reverse-removal alone does not kill established connections, so the phase-10 refusal semantics (app reconnects against a refused port) needed the second step.
- Receipt normalization is **calibrated per arm at warmup** (2.0 for python arms on this revision, 1.0 for kotlin) rather than assumed 1:1, per "Normalize by recorded workload"; the multiplier itself is finding F1. Calibration is coverage-enforced: each admitted announce targets a distinct synthetic peer destination, so unique `destHash` values must equal the admitted count and per-destination line counts must be uniform; incomplete warmup coverage and non-uniform per-destination gaps are rejected before a permissive multiplier can normalize them away. Window checks separately verify `distinct_announce_destinations == expected_distinct` from the worker reply and total receipts against the calibrated expectation, rejecting wholesale loss and coverage gaps. Those aggregate window counts cannot detect one lost announcement offset by a compensating duplicate on another destination, so packet-level delivery is not proven.
- Target protection: an explicitly selected emulator serial (`--serial`), explicit destructive-provisioning opt-in (`--allow-destructive-provisioning`), `ro.kernel.qemu=1` + `ro.build.type=userdebug` check enforced inside every `guarded_uninstall` path (including the Sentry-arm precheck), and a lab marker written at install; every uninstall enforces the disposable-target check and marker guard so a non-disposable target or populated emulator is rejected without modification. Cleanup owns resources in an outer scope from acquisition; `stop_arm` uses `adb shell am force-stop` and verifies processes exited and the reverse mapping was removed.
- Emulator, not the phone (10.0.0.249 unreachable); absolute CPU levels are not phone-representative, but arm-to-arm deltas are.

## Harness

The shared phase-10 scripts are taken from PR #1625's corrected infrastructure (`ci/announce-diagnostics` @ `93e793282`) and extended in place only with Phase 18 functionality: `cpu_metrics.py` (`count_log_severities`, `reconnect_attempts` marker, bounded in-window `window_lines`, `distinct_announce_destinations`), `device_collect.py` (root-mode `run_as`, UID fallback for emulator dumpsys, `log_shape`), `private_workload.py` (window-end epoch snapshot before the post control), plus new `build_arms.sh`, `variant_matrix.py`, `workload_worker.py`, `summarize_variant_matrix.py`, and `test_variant_matrix.py` (fake-ADB/synthetic tests: disposable-target protection, guarded uninstall, cleanup success/failure, worker warmup failure, partial event loss, duplicate receipts, missing window files, partial quiet pairs, cross-arm isolation, 1-vs-2-statement cost normalization). Phase-10 behavior and tests are unchanged (root-mode off by default). This results file is committed alongside the harness; the other `docs/battery-plans/` plan documents remain untracked per repository convention.
