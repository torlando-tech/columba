package network.columba.app.rns.backend.py

import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.rns.api.BackendCapabilities.BackendId
import network.columba.app.rns.api.BackendCapabilities.InterfaceCaps
import network.columba.app.rns.api.BackendCapabilities.MessagingCaps
import network.columba.app.rns.api.BackendCapabilities.PerformanceCaps
import network.columba.app.rns.api.BackendCapabilities.Support
import network.columba.app.rns.api.BackendCapabilities.TelemetryCaps
import network.columba.app.rns.api.BackendCapabilities.Versions

/**
 * Static capability snapshot published by [ChaquopyRnsBackend]'s
 * `capabilities` StateFlow.
 *
 * The capability deltas vs. the kotlin backend ([NATIVE_CAPABILITIES]):
 *
 * - **`hotReloadInterfaces = true`** — RNS 1.5.5 adds a live interface
 *   attach/detach/reload API (`Reticulum.attach_interface` /
 *   `detach_interface` / `reload_interface`), and `PythonRnsTransportAdmin`
 *   now drives it directly for add / edit / enable / disable changes, so the
 *   Python backend applies interface changes live just like the kotlin
 *   backend (no "Apply & Restart" dialog). A single changed interface is
 *   reloaded without touching the rest; if a live reload fails the backend
 *   falls back to the existing full-restart path as a safety net.
 * - **`batteryProfileTuning = UNSUPPORTED`** — the BLE-scan / multicast-lock
 *   / AutoInterface aggressiveness tuning lives in reticulum-kt. The Python
 *   stack has no equivalent runtime knob; the UI replaces the battery
 *   profile picker with a notice pointing at Android's battery settings.
 * - **`collectorHostMode = FULL`** — telemetry collector host mode is the
 *   *well-tested reference path*. `release/v0.10.x` shipped it with upstream
 *   LXMF doing the FIELD_TELEMETRY_STREAM encoding; the slim-Python design
 *   preserves that by having `PythonRnsTelemetry` call upstream LXMF
 *   directly. (It is the kotlin backend's lxmf-kt reimplementation that is
 *   [Support.EXPERIMENTAL] pending the A.11 parity test — not this one.)
 * - **`sharedInstanceAvailabilityChecks = true`** — upstream RNS can probe
 *   for a co-located shared `rnsd` instance.
 * - **`shareInstanceHosting = true`** — upstream Python RNS implements the
 *   `SharedInstanceServer` (RPC over TCP 37428) that lets other apps on the
 *   device route through this Reticulum instance. Toggling `share_instance =
 *   yes` in the rendered config promotes the daemon to master (or quietly
 *   yields to a co-located master per upstream's first-to-bind policy). UI
 *   exposes the toggle in Settings → Advanced on this backend only.
 * - **`announceIngressFilter = true`** — the pinned RNS 1.6.0 parses the
 *   `[filter]` section (`required_only`, `allowed_types`, `hop_limiter`) at
 *   construction, so the Announce filtering surface renders on this backend.
 *   Like the discovery knobs it is config-file-gated: changes apply on the
 *   next Reticulum restart, not live.
 * - **`autoconnectIfacOnlyFilter = false`** — upstream Python RNS has no
 *   knob that filters auto-connect by IFAC presence; reticulum-kt does. UI
 *   hides the IFAC-only Switch on this backend so the toggle doesn't
 *   silently lie about its runtime effect. Implementing the filter on the
 *   Python flavor needs a Columba-authored wrapper around
 *   `RNS.Discovery.autoconnect()` in `event_bridge.py` (slim-Python rule —
 *   no `rns_*.py` facade); tracked as a post-release follow-up.
 */
val PYTHON_CAPABILITIES: BackendCapabilities = BackendCapabilities(
    backendId = BackendId.PYTHON_CHAQUOPY,
    versions = Versions(
        reticulum = "Reticulum ${BuildConfig.PY_RNS_VERSION}",
        lxmf = "LXMF ${BuildConfig.PY_LXMF_VERSION}",
        // LXST-kt drives voice on both backends — the Python flavor does not
        // ship a Python LXST. Version is filled in by :rns-host at wiring time
        // (it owns the lxst-kt dependency); null here is the pre-wire default.
        lxst = null,
        // ble-reticulum is torlando-tech's own project, NOT a fork of someone
        // else's — so no "fork" label (unlike RNS/LXMF, which are forks).
        bleReticulum = "ble-reticulum ${BuildConfig.PY_BLE_RETICULUM_VERSION}",
    ),
    interfaces = InterfaceCaps(
        hotReloadInterfaces = true,
        // Discovery / autoconnect / IFAC-only settings are still config-file-
        // gated on the python backend (read at Reticulum() construction, no
        // live-update path). The UI must route those knobs through a full
        // restart (Apply), not a live setter — even though hotReloadInterfaces
        // is now true (RNS 1.5.5's per-interface attach/detach/reload API).
        liveDiscoveryManagement = false,
        autoconnectIfacOnlyFilter = false,
        // Slim RNS 1.4+ parses `autoconnect_interface_mode` in the [reticulum]
        // block and uses it for all auto-connected discovered interfaces.
        autoconnectInterfaceMode = true,
        // Full parity with the kotlin backend now that RNS 1.5.5 provides the
        // live attach/detach/reload API (no degradation to surface).
        degradationHint = null,
        // Python ColumbaRNodeInterface exposes the live KISS battery scalar;
        // Kotlin native RNode interfaces keep UNSUPPORTED and do not poll.
        rnodeBatteryReporting = Support.FULL,
    ),
    telemetry = TelemetryCaps(
        collectorHostMode = Support.FULL,
        storeOwnTelemetry = Support.FULL,
        allowedRequestersFilter = Support.FULL,
    ),
    messaging = MessagingCaps(
        outgoingResourceProgress = Support.FULL,
        incomingDirectResourceProgress = Support.FULL,
    ),
    performance = PerformanceCaps(
        batteryProfileTuning = Support.UNSUPPORTED,
        sharedInstanceAvailabilityChecks = true,
        shareInstanceHosting = true,
        announceIngressFilter = true,
    ),
)
