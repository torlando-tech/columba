package network.columba.app.rns.backend.kt

import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.rns.api.BackendCapabilities.BackendId
import network.columba.app.rns.api.BackendCapabilities.InterfaceCaps
import network.columba.app.rns.api.BackendCapabilities.MessagingCaps
import network.columba.app.rns.api.BackendCapabilities.PerformanceCaps
import network.columba.app.rns.api.BackendCapabilities.Support
import network.columba.app.rns.api.BackendCapabilities.TelemetryCaps
import network.columba.app.rns.api.BackendCapabilities.Versions

/**
 * Static capability snapshot published by [NativeRnsBackend]'s
 * `capabilities` StateFlow.
 *
 * Telemetry collector host mode is intentionally [Support.EXPERIMENTAL] until
 * Phase B's lxmf-kt encoder parity test promotes it to [Support.FULL] — the
 * reimplementation hasn't been parity-tested against upstream Python LXMF's
 * FIELD_TELEMETRY_STREAM encoder yet (see Plan A.11 / Phase B note in the
 * top-level plan doc). UI renders an "EXPERIMENTAL" pill in this state.
 */
val NATIVE_CAPABILITIES: BackendCapabilities = BackendCapabilities(
    backendId = BackendId.KOTLIN_NATIVE,
    versions = Versions(
        reticulum = "Reticulum-kt ${BuildConfig.RNS_KT_VERSION}",
        lxmf = "LXMF-kt ${BuildConfig.LXMF_KT_VERSION}",
        lxst = "LXST-kt ${BuildConfig.LXST_KT_VERSION}",
        bleReticulum = null,
    ),
    interfaces = InterfaceCaps(
        hotReloadInterfaces = true,
        // Live discovery / autoconnect setters (Transport.disableDiscovery,
        // setMaxAutoConnected, IFAC-only filter) apply without a restart.
        liveDiscoveryManagement = true,
        // Enforced in NativeRnsBackendImpl.createAutoconnectInterface(): when
        // `autoconnectIfacOnly` is set and a discovered interface didn't
        // advertise an IFAC netname, the factory returns null and skips it.
        autoconnectIfacOnlyFilter = true,
        // reticulum-kt's autoconnect path hardcodes its own mode logic
        // (AC_TRANSPORT_MODE) with no config knob.
        autoconnectInterfaceMode = false,
        // Native RNode interfaces do not expose a live battery scalar; keep the
        // absent sentinel and gate callers on UNSUPPORTED.
        rnodeBatteryReporting = Support.UNSUPPORTED,
    ),
    telemetry = TelemetryCaps(
        collectorHostMode = Support.EXPERIMENTAL,
        storeOwnTelemetry = Support.FULL,
        allowedRequestersFilter = Support.FULL,
        degradationHint = "lxmf-kt FIELD_TELEMETRY_STREAM encoder pending parity test against upstream Python LXMF",
    ),
    messaging = MessagingCaps(
        outgoingResourceProgress = Support.UNSUPPORTED,
        incomingDirectResourceProgress = Support.UNSUPPORTED,
    ),
    performance = PerformanceCaps(
        batteryProfileTuning = Support.FULL,
        sharedInstanceAvailabilityChecks = false,
        // RNS shared-instance hosting needs upstream Python RNS's
        // SharedInstanceServer (RPC over TCP 37428). reticulum-kt has no
        // equivalent server; UI hides the toggle on this backend.
        shareInstanceHosting = false,
        // The RNS 1.6.0 [filter] ingress gate is an upstream-RNS config-file
        // feature; reticulum-kt has no port yet. UI hides the Announce
        // filtering surface on this backend until the port lands.
        announceIngressFilter = false,
    ),
)
