package network.columba.app.rns.api

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.rns.api.model.DiscoveredInterface
import network.columba.app.rns.api.model.FailedInterface
import network.columba.app.rns.api.model.InterfaceConfig

/**
 * Interface management, battery profile tuning, RNode control, BLE
 * diagnostics, and the interface/diagnostic observable flows.
 *
 * Capability gating: the kotlin backend can hot-reload interface configs
 * without restarting the protocol stack
 * ([BackendCapabilities.InterfaceCaps.hotReloadInterfaces] = `true`); the
 * python backend requires a full restart and surfaces "Apply & Restart"
 * to the user. Battery-profile tuning is kotlin-only
 * ([BackendCapabilities.PerformanceCaps.batteryProfileTuning]).
 *
 * The reaction-received observable lives here (rather than in [RnsLxmf])
 * because it is implemented as a low-level diagnostic event channel
 * alongside `bleConnectionsFlow` / `debugInfoFlow` / `interfaceStatusFlow`,
 * not as a structured LXMF receive event.
 */
@Suppress("TooManyFunctions") // Mirrors Android-specific transport-admin surface; not splitting further.
interface RnsTransportAdmin {
    // ==================== Battery / Performance ====================

    /**
     * Apply a runtime battery/performance profile. Tunes BLE scan
     * intervals, multicast lock acquisition, and AutoInterface
     * aggressiveness without restarting the stack. Capability-gated by
     * [BackendCapabilities.PerformanceCaps.batteryProfileTuning].
     */
    fun setBatteryProfile(profile: BatteryProfile)

    // ==================== Hot-reload Interfaces ====================

    /** Reload network interfaces from the given config without restarting Reticulum. */
    suspend fun reloadInterfaces(configs: List<InterfaceConfig>)

    /**
     * Reload interfaces on a default-network transition, tagging the reload with
     * the Android default-network token and the observer's monotonically
     * increasing [reloadAttemptId] so the service's announce handler can wait for
     * a current reload attempt for that token. A canceled skip identifies the
     * specific old attempt it invalidates, so a late cancellation cannot cancel
     * a replacement attempt.
     *
     * Backends that do not need token correlation inherit the plain reload;
     * the IPC proxy overrides this to reach the service's AIDL transport admin,
     * and the service server records the token and attempt lifecycle for the
     * announce handler.
     */
    suspend fun reloadInterfacesForNetwork(
        configs: List<InterfaceConfig>,
        networkToken: String,
        reloadAttemptId: Long,
    ) = reloadInterfaces(configs)

    /**
     * Mark reload work the main-process observer has started but whose config
     * read or reload request has not reached the service yet. The service must
     * hold announces until this attempt either starts and finishes or reports a
     * skip, so an ordinary same-bucket skip cannot release before pending
     * observer reload work lands. Backends without an observer coordination
     * layer no-op.
     */
    suspend fun notifyInterfaceReloadPending(reloadAttemptId: Long) {}

    /**
     * Release the announce handler's wait when the main-process observer could
     * not issue a reload for [networkToken] (for example, its config read failed
     * or the transport filter did not change), or invalidate only the reload
     * attempt identified by [reloadAttemptId] when [canceled] is true. A
     * canceled skip never releases the wait or cancels a replacement attempt.
     * An [error] skip marks a failed transition so queued older reloads are
     * rejected; an ordinary same-bucket skip never supersedes pending reload
     * work. Backends without an observer coordination layer no-op.
     */
    suspend fun notifyInterfaceReloadSkipped(
        networkToken: String,
        reloadAttemptId: Long,
        canceled: Boolean = false,
        error: Boolean = false,
    ) {}

    /** Enable or disable interface discovery without restarting. */
    suspend fun setDiscoveryEnabled(enabled: Boolean)

    /** Update the auto-connect limit without restarting. */
    suspend fun setAutoconnectLimit(count: Int)

    /**
     * When enabled, auto-connect only accepts discovered interfaces that
     * published an IFAC network name. Useful on mixed-trust networks where
     * the user only wants Columba to auto-join known private networks.
     */
    suspend fun setAutoconnectIfacOnly(enabled: Boolean)

    // ==================== RNS 1.1.x Interface Discovery ====================

    /**
     * Get list of discovered interfaces from RNS 1.1.x discovery system.
     * Requires RNS 1.1.0 or later.
     *
     * @return List of DiscoveredInterface objects with interface info
     */
    suspend fun getDiscoveredInterfaces(): List<DiscoveredInterface>

    /**
     * Check if interface discovery and auto-connect is enabled.
     * Requires RNS 1.1.0 or later.
     *
     * @return true if RNS is configured to auto-connect discovered interfaces
     */
    suspend fun isDiscoveryEnabled(): Boolean

    /**
     * Get list of currently auto-connected interface endpoints.
     * Auto-connected interfaces are created dynamically by RNS discovery.
     * Requires RNS 1.1.0 or later.
     *
     * @return Set of endpoint strings like "host:port" for auto-connected interfaces
     */
    suspend fun getAutoconnectedEndpoints(): Set<String>

    // ==================== Shared instance ====================

    /**
     * Returns true if a co-located shared rnsd instance is reachable
     * (e.g., another app like Sideband published one). Capability-gated
     * by [BackendCapabilities.PerformanceCaps.sharedInstanceAvailabilityChecks].
     */
    suspend fun isSharedInstanceAvailable(): Boolean

    /**
     * Returns true if this Reticulum instance is itself acting as the shared
     * instance master (other apps on the device can RPC into it via TCP
     * 37428). Distinct from [isSharedInstanceAvailable], which is true for
     * EITHER "we are the master" or "we are connected to one." The UI uses
     * this to distinguish the "Hosting Shared Instance" banner state from
     * the "Connected to Shared Instance" client state.
     *
     * Capability-gated by
     * [BackendCapabilities.PerformanceCaps.shareInstanceHosting] — backends
     * that report `false` always return `false` here.
     */
    suspend fun isHostingSharedInstance(): Boolean

    /**
     * Returns a pasteable Reticulum access configuration for this live shared-instance host.
     * Returns null unless this process is currently the host. Implementations must not persist
     * or include this secret-bearing value in diagnostic surfaces.
     */
    suspend fun getSharedInstanceAccessConfig(): String?

    // ==================== Diagnostics ====================

    /** Free-form key/value debug snapshot. Surfaced on the developer screen. */
    suspend fun getDebugInfo(): Map<String, Any>

    /**
     * Get list of interfaces that failed to initialize.
     * Returns a list of FailedInterface objects containing the interface name and error message.
     */
    suspend fun getFailedInterfaces(): List<FailedInterface>

    /**
     * Get statistics for a specific interface.
     *
     * @param interfaceName The name of the interface
     * @return Map containing interface stats (online, rxb, txb) or null if not found
     */
    suspend fun getInterfaceStats(interfaceName: String): Map<String, Any>?

    // ==================== RNode ====================

    /**
     * Attempt to reconnect to the RNode interface.
     * Use this when the RNode has disconnected and automatic reconnection has failed.
     */
    suspend fun reconnectRNodeInterface()

    /**
     * Last reported RSSI from the connected RNode in dBm. Returns -100
     * (effectively the noise floor) when no RNode is connected so callers
     * don't need a separate "absent" branch in the signal-strength UI.
     */
    fun getRNodeRssi(): Int

    /**
     * Last reported RNode battery level in percent (0-100). Returns -1
     * (the RNODE_BATTERY_ABSENT convention) when no RNode is connected or the
     * firmware has not emitted a battery frame yet, so callers don't need a
     * separate "absent" branch.
     *
     * Unlike [getRNodeRssi] this is `suspend` and performs a live fetch on
     * every call (the Python backend reads the current value off the live
     * RNode interface), not a cached bind-time snapshot.
     */
    suspend fun getRNodeBattery(): Int

    /**
     * Whether an RNode transport interface is currently live and online, as
     * reported by one provider-owned source of truth (live interfaces,
     * reconnect transitions and detach/removal). Battery pollers subscribe to
     * this and start/stop without calling [getRNodeBattery] to decide whether
     * to poll; an absent battery reading (-1) while available means "unknown
     * firmware value", not absent hardware. Kotlin native reports false because
     * [BackendCapabilities.InterfaceCaps.rnodeBatteryReporting] is UNSUPPORTED.
     */
    val rnodeAvailableFlow: StateFlow<Boolean>

    // ==================== BLE ====================

    /**
     * JSON-encoded snapshot of currently connected BLE peers, suitable
     * for direct rendering on the BLE diagnostic screen. Empty array
     * (`"[]"`) when no peers are connected.
     */
    fun getBleConnectionDetails(): String

    // ==================== Observable diagnostic flows ====================

    /**
     * Pulses (Unit emissions) whenever any interface status changes —
     * online/offline transitions, autoconnect link up/down, etc. UI
     * subscribes to refresh the network panel without re-querying every
     * tick.
     */
    val interfaceStatusChanged: SharedFlow<Unit>

    /**
     * Stream of BLE connection event descriptions. Emitted on connect/
     * disconnect/RSSI-change for each tracked BLE peer. Format is
     * implementation-defined (JSON string today) — diagnostic-only.
     */
    val bleConnectionsFlow: SharedFlow<String>

    /** Stream of free-form debug log lines for the developer screen. */
    val debugInfoFlow: SharedFlow<String>

    /**
     * Stream of lightweight interface status JSON payloads. Python providers
     * emit `{"updates":{name:bool},"published_at_ms":ms}`; the Kotlin native
     * provider emits `{name:bool,"published_at_ms":ms}`. Consumers reject
     * replay payloads whose `published_at_ms` predates an authoritative
     * snapshot fetch; payloads without the optional timestamp are treated as
     * live for older-provider compatibility. Kotlin providers replay the
     * latest status.
     */
    val interfaceStatusFlow: SharedFlow<String>

    /**
     * Narrow transport-interface snapshot rows for recurring status screens.
     *
     * Each row carries the fields InterfaceManagement displays: name, type,
     * online, parent_name, can_send, rx_bytes, tx_bytes, optional
     * status_reason and optional per-interface battery. It intentionally omits
     * the transport-wide diagnostics (path/announce/link table sizes, lock and
     * monitoring state) returned by [getDebugInfo]. Recurring UI stats must use
     * this method or [getInterfaceStats] instead of [getDebugInfo].
     *
     * Compatibility contract: this method is part of the same APK-bundled
     * AIDL surface as [getDebugInfo]; UI and service always ship together, so
     * there is no older-binder fallback to a full diagnostics snapshot. A
     * binder missing the new method surfaces an IPC failure rather than
     * silently reintroducing the full snapshot. Simultaneous reads coalesce
     * within one bound backend generation; completed reads are not cached
     * across calls or generation rebinds.
     */
    suspend fun getInterfaceStatusSnapshot(): List<Map<String, Any>>

    /**
     * Stream of narrow interface snapshot JSON payloads (the same shape as
     * [getInterfaceStatusSnapshot] wrapped as
     * `{"interfaces":[...],"published_at_ms":ms}`). Replays the latest payload
     * to a late subscriber; consumers apply events under the screen's mutex and
     * reject replay payloads whose `published_at_ms` predates an authoritative
     * snapshot fetch. Payloads without the optional timestamp are treated as
     * live for older-provider compatibility. Python providers emit this shape
     * after live reloads instead of the full debug snapshot.
     */
    val interfaceStatusSnapshotFlow: SharedFlow<String>

    /**
     * Stream of inbound LXMF reaction frames (`FIELD_REACTION` 0x40, with a
     * legacy 0x10 parse fallback). Surfaced as a
     * low-level diagnostic channel here rather than in [RnsLxmf] because
     * the transport reads them off the same packet pipeline as the BLE/
     * interface diagnostic events; the message-list ViewModel parses the
     * JSON payloads to update reaction badges.
     */
    val reactionReceivedFlow: SharedFlow<String>
}
