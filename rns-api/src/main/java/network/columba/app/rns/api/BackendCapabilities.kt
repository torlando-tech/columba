package network.columba.app.rns.api

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/**
 * Snapshot of what a backend implementation supports, observed by the UI to
 * gate features that are kotlin-only or python-only.
 *
 * Structured as a tree (one sub-record per feature area) rather than a flat
 * boolean bag so that grouping forces "which family does this belong to"
 * thinking at the call site, and groups of related capabilities can grow
 * without touching unrelated code.
 *
 * Surfaced as a `StateFlow<BackendCapabilities>` on the root [RnsBackend]
 * binding — observable so runtime-mutable capabilities (LXST jar load
 * status, RNode disconnects, etc.) propagate to the UI without a re-bind.
 *
 * @see Support for the per-feature tri-state.
 * @see BackendId for which implementation is bound.
 */
@Parcelize
data class BackendCapabilities(
    val backendId: BackendId,
    val versions: Versions,
    val interfaces: InterfaceCaps,
    val telemetry: TelemetryCaps,
    val performance: PerformanceCaps,
    val messaging: MessagingCaps = MessagingCaps(),
) : Parcelable {
    /**
     * Versions of the underlying protocol libraries. Co-located with
     * capability flags so the About screen reads them in one IPC roundtrip
     * instead of four. `null` means the library isn't shipped on this
     * backend (e.g., LXST has no python equivalent today).
     */
    @Parcelize
    data class Versions(
        val reticulum: String?,
        val lxmf: String?,
        val lxst: String?,
        val bleReticulum: String?,
    ) : Parcelable

    /**
     * Interface management capabilities. Both backends can hot-reload RNS
     * interface configs without restarting the protocol stack: the kotlin
     * backend re-drives its native interface factory, and the python backend
     * drives RNS 1.5.5's live `Reticulum.attach_interface` / `detach_interface`
     * / `reload_interface` API. A failed live reload on the python backend
     * falls back to a full restart as a safety net.
     *
     * `hotReloadInterfaces` is a single boolean rather than a tri-state
     * because every realistic implementation either applies live or
     * requires a restart — there is no "unsupported" state where interface
     * changes have no path to take effect at all.
     *
     * `autoconnectIfacOnlyFilter` reports whether the backend enforces the
     * "skip auto-connect for interfaces that didn't advertise an IFAC
     * netname" filter. Reticulum-kt enforces it in its auto-connect
     * factory; upstream Python RNS has no equivalent knob and silently
     * ignores any `autoconnect_ifac_only` config option. UI hides the
     * IFAC-only Switch on backends that report `false` so the toggle
     * doesn't silently lie about its effect.
     *
     * `autoconnectInterfaceMode` reports whether the backend supports
     * setting the interface mode for auto-connected discovered interfaces
     * via the `autoconnect_interface_mode` config key. The Python backend
     * (slim RNS 1.4+) honours it; reticulum-kt autoconnect has no mode
     * knob. UI hides the mode selector on backends that report `false`.
     */
    @Parcelize
    data class InterfaceCaps(
        val hotReloadInterfaces: Boolean,
        val autoconnectIfacOnlyFilter: Boolean = false,
        val autoconnectInterfaceMode: Boolean = false,
        /**
         * Whether the backend can apply discovery / autoconnect / IFAC-only
         * settings live (no restart). This is deliberately SEPARATE from
         * [hotReloadInterfaces]: a backend can hot-reload user interfaces
         * (kotlin native factory, or python RNS 1.5.5's attach/detach/reload API)
         * while still reading the RNS discovery / autoconnect config values only
         * at `Reticulum()` construction, with no live-update path.
         *
         * - kotlin backend: `true` — `Transport.disableDiscovery()` /
         *   `setMaxAutoConnected` apply live.
         * - python backend: `false` — the discovery / autoconnect knobs are
         *   config-file-gated (read at `Reticulum()` construction); the UI must
         *   route them through a full restart (Apply) rather than a live setter.
         *
         * Default `false` is the safe sentinel: a backend that doesn't advertise
         * live discovery management keeps the Apply/restart path for those knobs.
         */
        val liveDiscoveryManagement: Boolean = false,
        val degradationHint: String? = null,
        /**
         * Whether [RnsTransportAdmin.getRNodeBattery] can read a live RNode
         * battery percentage. The Python adapter exposes the live KISS battery
         * scalar on its `ColumbaRNodeInterface`; the Kotlin native backend does
         * not report RNode battery and keeps the absent sentinel. Callers gate
         * battery polling on this capability instead of polling unconditionally.
         */
        val rnodeBatteryReporting: Support = Support.UNSUPPORTED,
    ) : Parcelable

    /**
     * Telemetry collector host-mode capabilities. The python backend ships
     * upstream LXMF's well-tested FIELD_TELEMETRY_STREAM encoder; the
     * kotlin backend uses lxmf-kt's reimplementation which needs a parity
     * test pass before being trusted (Phase A.11). If parity fails, the
     * kotlin flag downgrades to [Support.EXPERIMENTAL] until lxmf-kt is
     * fixed — no UI change required beyond rendering a "Beta" pill.
     */
    @Parcelize
    data class TelemetryCaps(
        val collectorHostMode: Support,
        val storeOwnTelemetry: Support,
        val allowedRequestersFilter: Support,
        val degradationHint: String? = null,
    ) : Parcelable

    /** Live LXMF Resource progress. Propagation-node sync has its own existing state flow. */
    @Parcelize
    data class MessagingCaps(
        val outgoingResourceProgress: Support = Support.UNSUPPORTED,
        val incomingDirectResourceProgress: Support = Support.UNSUPPORTED,
    ) : Parcelable

    /**
     * Performance-tuning capabilities that aren't strictly protocol
     * concerns. `batteryProfileTuning` adjusts BLE scan intervals,
     * multicast lock acquisition, and AutoInterface aggressiveness — only
     * the kotlin backend has the hooks. `sharedInstanceAvailabilityChecks`
     * lets the UI detect when a co-located rnsd shared instance is
     * present; only python upstream RNS exposes the necessary check.
     *
     * `shareInstanceHosting` reports whether this backend can publish
     * itself as an RNS shared instance (TCP 37428 master) so other RNS
     * apps on the device (Sideband, rnsd, ...) can RPC through it.
     * Upstream Python RNS implements the RPC server; reticulum-kt has no
     * equivalent. UI hides the "Share Instance" toggle in Advanced
     * settings on backends that report `false` so the option doesn't
     * appear where it has no effect.
     *
     * `announceIngressFilter` reports whether this backend honours the
     * RNS 1.6.0 `[filter]` ingress gate (`required_only` + `allowed_types`
     * + `hop_limiter`). Upstream Python RNS parses it at construction;
     * reticulum-kt has no port yet, so the UI hides the whole Announce
     * filtering surface (Advanced row + options screen) on backends that
     * report `false`.
     */
    @Parcelize
    data class PerformanceCaps(
        val batteryProfileTuning: Support,
        val sharedInstanceAvailabilityChecks: Boolean,
        val shareInstanceHosting: Boolean = false,
        val announceIngressFilter: Boolean = false,
    ) : Parcelable

    /**
     * Tri-state per-feature support indicator.
     *
     * - [FULL]: feature is implemented and ready for production use.
     * - [UNSUPPORTED]: feature is not implemented; UI should hide or
     *   replace the entry point with an unavailable-notice.
     * - [EXPERIMENTAL]: feature is implemented but not yet trust-validated
     *   (e.g., a port that hasn't passed its parity test). UI should
     *   render with a "Beta" indicator.
     */
    enum class Support {
        FULL,
        UNSUPPORTED,
        EXPERIMENTAL,
    }

    /**
     * Which backend implementation is bound. The UI uses this for
     * informational purposes (About screen, debug tooling); behavior gates
     * should test specific capability flags rather than branching on
     * backend identity, so the seam can grow new backends without churning
     * UI code.
     */
    enum class BackendId {
        KOTLIN_NATIVE,
        PYTHON_CHAQUOPY,
    }

    companion object {
        /**
         * Sentinel snapshot returned by the IPC layer before a backend binding
         * has been established (e.g., from the early seed of the UI-side
         * `StateFlow<BackendCapabilities>` between `RnsBackendClient`
         * construction and `connect()` completing). Every capability is the
         * safe-default; UI code that gates on a capability before the first
         * real snapshot lands behaves as though the backend can't honour it,
         * which is correct: there is no backend.
         */
        val UNKNOWN: BackendCapabilities = BackendCapabilities(
            backendId = BackendId.KOTLIN_NATIVE,
            versions = Versions(null, null, null, null),
            interfaces = InterfaceCaps(
                hotReloadInterfaces = false,
                autoconnectIfacOnlyFilter = false,
                rnodeBatteryReporting = Support.UNSUPPORTED,
            ),
            telemetry = TelemetryCaps(
                collectorHostMode = Support.UNSUPPORTED,
                storeOwnTelemetry = Support.UNSUPPORTED,
                allowedRequestersFilter = Support.UNSUPPORTED,
            ),
            performance = PerformanceCaps(
                batteryProfileTuning = Support.UNSUPPORTED,
                sharedInstanceAvailabilityChecks = false,
                shareInstanceHosting = false,
                announceIngressFilter = false,
            ),
        )
    }
}
