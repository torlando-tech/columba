package network.columba.app.rns.backend.py

import android.util.Log
import com.chaquo.python.PyObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import network.columba.app.domain.util.HexCodec
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.rns.api.model.DiscoveredInterface
import network.columba.app.rns.api.model.FailedInterface
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.rns.api.util.SingleFlight
import org.json.JSONObject

/**
 * `RnsTransportAdmin` over upstream Python RNS, driven through Chaquopy.
 *
 * Per the dual-build plan this sub-impl is **mostly no-op + `UNSUPPORTED`
 * capability** for one surface, and that is plan-sanctioned, not a cop-out:
 *
 *  - **Battery profile tuning** ([setBatteryProfile]) — the BLE-scan /
 *    multicast-lock / AutoInterface aggressiveness knobs live in reticulum-kt;
 *    Python RNS has no equivalent. `batteryProfileTuning = UNSUPPORTED`, and the
 *    UI capability-gate keeps [setBatteryProfile] from being called at all.
 *
 * **Hot-reload** ([reloadInterfaces]) is a real implementation on RNS 1.5.5+:
 * the live `attach_interface` / `detach_interface` / `reload_interface` API
 * applies a name-based diff against `RNS.Transport.interfaces` (mirroring the
 * kotlin backend's `syncInterfaces`), after rewriting `<configdir>/config` with
 * the new interface set. [setDiscoveryEnabled], [setAutoconnectLimit] and
 * [setAutoconnectIfacOnly] remain config-restart-gated — those discovery
 * settings are read from the RNS `config` file at `Reticulum()` construction
 * with no live-update path, so they take effect on the next Apply & Restart.
 *
 * The *read* surfaces ([getDiscoveredInterfaces], [isDiscoveryEnabled],
 * [getAutoconnectedEndpoints], [isSharedInstanceAvailable], [getDebugInfo],
 * [getInterfaceStats]) are real best-effort calls into `RNS.Transport` /
 * `RNS.Reticulum` — upstream 1.5.5 exposes all of them. Where the upstream
 * shape genuinely needs on-device iteration the method is an honest stub with a
 * `TODO(on-device)` marker — never a silent fake.
 */
@Suppress("TooManyFunctions") // Mirrors the RnsTransportAdmin contract surface 1:1.
class PythonRnsTransportAdmin(
    private val runtime: PythonRnsRuntime,
    private val events: PythonEventBridge,
) : RnsTransportAdmin {
    private companion object {
        const val TAG = "PythonRnsTransportAdmin"

        /** Noise-floor sentinel the contract documents for "no RNode connected". */
        const val RNODE_RSSI_ABSENT = -100

        /** Absent-sentinel for "no RNode battery reading yet / no RNode connected". */
        const val RNODE_BATTERY_ABSENT = -1

        /** Empty JSON array — the contract's documented "no BLE peers" value. */
        const val EMPTY_JSON_ARRAY = "[]"
    }

    // These four flows are mostly idle in this structural cut: upstream RNS has
    // no global interface/BLE status event stream (status is per-Interface,
    // polled). They are owned here so consumers can subscribe unconditionally;
    // wiring them to real upstream events is on-device follow-up.
    private val _interfaceStatusChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    private val _bleConnectionsFlow = MutableSharedFlow<String>(replay = 1, extraBufferCapacity = 16)
    private val _debugInfoFlow = MutableSharedFlow<String>(extraBufferCapacity = 64)
    private val _interfaceStatusFlow =
        MutableSharedFlow<String>(
            replay = 1,
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    private val _interfaceStatusSnapshotFlow =
        MutableSharedFlow<String>(
            replay = 1,
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    override val interfaceStatusChanged: SharedFlow<Unit> = _interfaceStatusChanged.asSharedFlow()
    override val bleConnectionsFlow: SharedFlow<String> = _bleConnectionsFlow.asSharedFlow()
    override val debugInfoFlow: SharedFlow<String> = _debugInfoFlow.asSharedFlow()
    override val interfaceStatusSnapshotFlow: SharedFlow<String> = _interfaceStatusSnapshotFlow.asSharedFlow()
    override val interfaceStatusFlow: SharedFlow<String> = _interfaceStatusFlow.asSharedFlow()
    override val rnodeAvailableFlow: StateFlow<Boolean> = events.rnodeAvailable

    private val interfaceStatsReads = SingleFlight<String, Map<String, Any>?>()
    private val snapshotReads = SingleFlight<Unit, InterfaceStatsSnapshot>()
    private val batteryReads = SingleFlight<Unit, Int>()

    /**
     * Serializes the whole live-reload sequence (read baseline -> rewrite config ->
     * apply the detach/reload/attach ops -> record the baseline). The reload is a
     * multi-step read-modify-write of shared state: `PythonRnsRuntime.lastAppliedInterfaces`,
     * the on-disk config, and `RNS.Transport.interfaces`. Two callers can reach it
     * concurrently - the interface screen (syncNativeInterfaces) and the
     * transport-change observer (InterfaceTransportObserver), each with its own
     * cancel-once job - so without this lock a transport-change reload could switch
     * to cellular interfaces while a stale screen reload records its Wi-Fi baseline
     * afterwards, leaving a connection live that the saved settings no longer allow.
     * Held across the entire body of [reloadInterfaces]; a caller cancelled while
     * waiting throws CancellationException (not a reload failure), and a mid-body
     * cancellation is caught by [reloadInterfaces] and rethrown, so the lock is
     * always released.
     */
    private val liveReloadMutex = Mutex()

    /** Publish one replayable RNode status delta without re-entering Python. */
    fun publishRNodeOnlineStatus(
        interfaceName: String,
        isOnline: Boolean,
    ) {
        val payload =
            JSONObject()
                .put("updates", JSONObject().put(interfaceName, isOnline))
                .put("published_at_ms", System.currentTimeMillis())
                .toString()
        check(_interfaceStatusFlow.tryEmit(payload)) {
            "Unable to publish replayable RNode status update"
        }
    }

    // ===== BLE peer connection details (Network Status "BLE Connections" card) =====
    // The host wires the live KotlinBLEBridge in via attachBleSource() right after
    // creating it (HostBackendModule), as the rns-api BleConnectionSource seam — this
    // module can't reference KotlinBLEBridge directly (reverse dep). We observe it
    // (push -> _bleConnectionsFlow) and query it (pull -> getBleConnectionDetails).
    // replay=1 means a UI subscriber that opens Network Status *after* a peer
    // connected still sees the current peers.
    @Volatile private var bleSource: network.columba.app.rns.api.BleConnectionSource? = null
    private val bleListener =
        network.columba.app.rns.api.BleConnectionsListener { json -> _bleConnectionsFlow.tryEmit(json) }

    /**
     * Attach the host-side BLE bridge as the live connection source. Idempotent:
     * re-attaching swaps the source and re-seeds the flow with current peers.
     *
     * `@Synchronized` so the remove-old/swap/add-new sequence is atomic — a
     * concurrent or re-entrant call must not leave [bleListener] registered on
     * two sources (which would double-emit on [_bleConnectionsFlow]).
     */
    @Synchronized
    fun attachBleSource(source: network.columba.app.rns.api.BleConnectionSource) {
        bleSource?.removeBleConnectionsListener(bleListener)
        bleSource = source
        source.addBleConnectionsListener(bleListener)
        // Seed current peers so the replay-1 flow + first pull reflect connections
        // established before this wiring (or before the UI subscribed).
        _bleConnectionsFlow.tryEmit(source.currentBleConnectionsJson())
    }

    /** Reaction frames are sourced from the shared event bridge (LXMF Field 16). */
    override val reactionReceivedFlow: SharedFlow<String> = events.reactionReceived

    // ==================== Battery / Performance ====================

    override fun setBatteryProfile(profile: BatteryProfile) {
        // Documented no-op. batteryProfileTuning is UNSUPPORTED on the python
        // backend (see PythonCapabilities) — the UI capability-gate replaces the
        // profile picker with an Android-battery-settings notice, so this is not
        // reached in practice. Must not throw: this is a non-suspend fun with no
        // Result channel, and the contract treats it as fire-and-forget.
        Log.i(TAG, "setBatteryProfile($profile): no-op — battery tuning UNSUPPORTED on python backend")
    }

    // ==================== Hot-reload Interfaces ====================

    override suspend fun reloadInterfaces(configs: List<InterfaceConfig>) {
        // RNS 1.5.5 live interface management — replaces the documented no-op that
        // used to short-circuit this path to a full service restart.
        //
        // The 1.5.5 API (attach_interface / detach_interface / reload_interface) is
        // keyed by the config [[section]] name and re-reads <configdir>/config on
        // every call. So: rewrite the config with the new interface set (same
        // instance-mode flags — see PythonRnsRuntime.rewriteConfigForLiveReload),
        // then apply the diff against the live interfaces in RNS.Transport.
        //
        // The diff has three buckets (see LiveReloadPlan.compute):
        //   - detach:  live but no longer desired
        //   - attach:  desired but not yet live
        //   - reload:  present in both, but the parameters changed since the last
        //              successful apply (a host/port/passphrase edit). RNS 1.5.5's
        //              reload_interface (detach + re-attach) applies these live —
        //              before 1.5.5 this path silently left them untouched and the
        //              caller had no way to surface a restart for the edit.
        //
        // Every live operation is tri-state (True / False / None); because each
        // bucket is computed against the live set, the outcome is unambiguous, and
        // a genuine failure throws so the caller falls back to Apply & Restart
        // instead of reporting a silent success.
        //
        // The whole sequence (read baseline -> rewrite config -> apply ops ->
        // record baseline) is one read-modify-write of shared state, so it is
        // serialized under [liveReloadMutex]: the interface screen and the
        // transport-change observer each call this with their own jobs, and an
        // interleaved pair could otherwise leave a connection live that the saved
        // settings no longer allow.
        liveReloadMutex.withLock {
            pyCall {
                runtime.requireRunning()

                val reticulum = runtime.reticulumInstance
                    ?: error("reloadInterfaces: reticulumInstance is null (start() not run)")

                val desired = configs.filter { it.enabled }.associateBy { it.name }
                val running = liveUserInterfaceNames()  // throws on read failure
                val baseline = runtime.lastAppliedInterfaces

                val plan = LiveReloadPlan.compute(running, desired, baseline)

                try {
                    // Rewrite the config BEFORE any attach/detach/reload so the live API
                    // reads the new [interfaces] block (the API re-reads
                    // <configdir>/config per call).
                    runtime.rewriteConfigForLiveReload(configs)

                    // Apply the diff, advancing the baseline per successful operation. A
                    // partial failure (one op succeeds, a later one fails and throws) must
                    // still have recorded the interfaces that DID apply - otherwise a
                    // later delete of one of them would have no name to detach and it
                    // would stay live invisibly. The throw on failure still surfaces
                    // Apply & Restart.
                    for (name in plan.toDetach) {
                        if (callInterfaceOp(reticulum, "detach_interface", name)) {
                            runtime.forgetAppliedInterface(name)
                        } else {
                            error("Hot-reload: detach_interface(\"$name\") failed; needs a restart to apply")
                        }
                    }
                    for (name in plan.toReload) {
                        if (callInterfaceOp(reticulum, "reload_interface", name)) {
                            runtime.upsertAppliedInterface(name, desired.getValue(name))
                        } else {
                            error("Hot-reload: reload_interface(\"$name\") failed; needs a restart to apply")
                        }
                    }
                    for (name in plan.toAttach) {
                        if (callInterfaceOp(reticulum, "attach_interface", name)) {
                            runtime.upsertAppliedInterface(name, desired.getValue(name))
                        } else {
                            error("Hot-reload: attach_interface(\"$name\") failed; needs a restart to apply")
                        }
                    }
                    runtime.reorderAppliedInterfaces(configs.filter { it.enabled }.map { it.name })
                } finally {
                    cleanupOrphanedInterfacesAfterReload(runtime)
                }

                val untouched = (desired.keys intersect running) - plan.toReload
                Log.i(
                    TAG,
                    "Hot-reload complete: detached ${plan.toDetach}, reloaded ${plan.toReload}, " +
                        "attached ${plan.toAttach}, untouched $untouched",
                )
                Unit
            }
        }
        runCatching { publishInterfaceStatusSnapshot() }
            .onFailure { Log.w(TAG, "Failed to publish narrow interface snapshot after reload", it) }
    }

    private suspend fun publishInterfaceStatusSnapshot() {
        val snapshot = getInterfaceStatusSnapshot()
        _interfaceStatusSnapshotFlow.emit(
            JSONObject(mapOf("interfaces" to snapshot))
                .put("published_at_ms", System.currentTimeMillis())
                .toString(),
        )
    }

    /**
     * Call a 1.5.5 live-interface method by name and interpret its tri-state
     * return as "did the operation succeed".
     *
     * Upstream returns `True` on success, `False` on a genuine failure, and `None`
     * for the "nothing to do / can't be done here" case (e.g. attach on a name
     * already live, detach on a name not live). Because each operation is only
     * issued for a name in the correct set (see [LiveReloadPlan.compute]), `True`
     * is the only success and anything else means the live stack did not end up
     * where we want it — so report `false` and let the caller surface a restart.
     *
     * `takeIfNotNone()` folds Python `None` into Kotlin null; a Python boolean is
     * a non-null `PyObject` that converts cleanly to `Boolean`.
     */
    private fun callInterfaceOp(reticulum: PyObject, method: String, name: String): Boolean {
        val result = reticulum.callAttr(method, name)
        val ok = result.takeIfNotNone()?.toJava(Boolean::class.javaObjectType) ?: false
        Log.i(TAG, "Hot-reload: $method(\"$name\") -> ${result.takeIfNotNone()?.toString() ?: "None"} (ok=$ok)")
        return ok
    }

    override suspend fun setDiscoveryEnabled(enabled: Boolean) =
        pyCall {
            // Honest minimal stub: discovery is config-file driven on python
            // (Reticulum reads `discover_interfaces` / `autoconnect_discovered_
            // interfaces` at construction). Changing it takes effect on the next
            // Apply & Restart.
            // TODO(on-device): persist `enabled` into the next-restart RNS config
            // so the restart actually picks it up.
            Log.i(TAG, "setDiscoveryEnabled($enabled): config-restart-gated on python backend")
            Unit
        }

    override suspend fun setAutoconnectLimit(count: Int) =
        pyCall {
            // Honest minimal stub — config-restart-gated, same as
            // setDiscoveryEnabled.
            // TODO(on-device): persist `count` into the next-restart RNS config.
            Log.i(TAG, "setAutoconnectLimit($count): config-restart-gated on python backend")
            Unit
        }

    override suspend fun setAutoconnectIfacOnly(enabled: Boolean) =
        pyCall {
            // Honest minimal stub — config-restart-gated, same as
            // setDiscoveryEnabled.
            // TODO(on-device): persist `enabled` into the next-restart RNS config.
            Log.i(TAG, "setAutoconnectIfacOnly($enabled): config-restart-gated on python backend")
            Unit
        }

    // ==================== RNS 1.1.x Interface Discovery ====================

    override suspend fun getDiscoveredInterfaces(): List<DiscoveredInterface> =
        pyCall {
            // RNS.Transport.discovery_handler is a class attribute, None until
            // RNS brings up discovery (config `discover_interfaces = yes`).
            // When present it exposes list_discovered_interfaces() ->
            // list[dict].
            //
            // The whole snapshot is serialized to a JSON string PYTHON-side
            // (event_bridge.serialize_discovered_interfaces) and crossed as a
            // single string. The old path read ~28 keys off each per-interface
            // dict through Chaquopy; with a few hundred discovered interfaces
            // that was ~15,000 JNI crossings and dominated the screen's load
            // time (a 10s+ spinner). One callAttr + one string crossing is
            // O(1) in the interface count. The serializer also applies the
            // value -> stamp_value and sf/cr -> spreading_factor/coding_rate
            // remaps, so the JSON already matches DiscoveredInterface
            // .parseFromJson's expected shape.
            val handler = transport()["discovery_handler"]
            val json = runtime.eventBridge
                .callAttr("serialize_discovered_interfaces", handler)
                ?.toJava(String::class.javaObjectType)
                ?: "[]"
            DiscoveredInterface.parseFromJson(json)
        }

    override suspend fun isDiscoveryEnabled(): Boolean =
        pyCall {
            // RNS.Reticulum.should_autoconnect_discovered_interfaces() is the
            // static that reflects the live `autoconnect_discovered_interfaces`
            // config value (> 0). Also peek at the name-mangled class attr
            // directly so we can disambiguate "class attribute is False"
            // from "method returned False through some other path" while
            // debugging the post-restart subtitle bug.
            val reticulumClass = runtime.rnsModule["Reticulum"]
            val result = reticulumClass
                ?.callAttr("should_autoconnect_discovered_interfaces")
                ?.toJava(Boolean::class.javaObjectType) ?: false
            val rawAttr = runCatching {
                reticulumClass?.get("_Reticulum__autoconnect_discovered_interfaces")?.toString()
            }.getOrNull()
            val discoverAttr = runCatching {
                reticulumClass?.get("_Reticulum__discover_interfaces")?.toString()
            }.getOrNull()
            Log.i(
                TAG,
                "isDiscoveryEnabled() → $result " +
                    "(_Reticulum__autoconnect_discovered_interfaces=$rawAttr, " +
                    "_Reticulum__discover_interfaces=$discoverAttr)",
            )
            result
        }

    override suspend fun getAutoconnectedEndpoints(): Set<String> =
        pyCall {
            // Auto-connected interfaces are tagged by RNS.Discovery with an
            // `autoconnect_hash` attribute; their formatted name (str(iface)) is
            // the "host:port"-ish endpoint string the contract asks for. Filter
            // via builtins.hasattr — PyObject has no hasattr shortcut.
            val interfaces = transport()["interfaces"] ?: return@pyCall emptySet()
            val builtins = runtime.python.builtins
            builtins.callAttr("list", interfaces).asList()
                .filter { iface ->
                    builtins.callAttr("hasattr", iface, "autoconnect_hash")
                        ?.toJava(Boolean::class.javaObjectType) == true
                }
                .mapNotNull { iface -> iface.toString().takeIf { it.isNotEmpty() } }
                .toSet()
        }

    // ==================== Shared instance ====================

    override suspend fun isSharedInstanceAvailable(): Boolean =
        pyCall {
            // Real best-effort check. The live Reticulum instance records
            // whether it connected to a co-located shared rnsd
            // (`is_connected_to_shared_instance`) or is itself acting as the
            // shared instance (`is_shared_instance`). Either means a shared
            // instance is present on this host.
            val instance = runtime.reticulumInstance ?: return@pyCall false
            val connected = instance["is_connected_to_shared_instance"]
                ?.toJava(Boolean::class.javaObjectType) ?: false
            val isShared = instance["is_shared_instance"]
                ?.toJava(Boolean::class.javaObjectType) ?: false
            connected || isShared
        }

    override suspend fun isHostingSharedInstance(): Boolean =
        pyCall {
            // Distinct from isSharedInstanceAvailable: only true when WE
            // own TCP 37428, not when we're a client of someone else who
            // does. Upstream Reticulum tracks this in `is_shared_instance`
            // (set true in `__create_default_config` when share_instance=yes
            // and the bind succeeds; left false when first-to-bind was
            // already taken and we fell back to RPC client mode).
            val instance = runtime.reticulumInstance ?: return@pyCall false
            instance["is_shared_instance"]
                ?.toJava(Boolean::class.javaObjectType) ?: false
        }

    override suspend fun getSharedInstanceAccessConfig(): String? =
        pyCall { sharedInstanceAccessConfig(runtime.reticulumInstance) }

    // ==================== Diagnostics ====================

    override suspend fun getDebugInfo(): Map<String, Any> =
        pyCall {
            // Mirror NativeRnsBackendImpl.getDebugInfo()'s key set exactly. The
            // Network Status screen (DebugViewModel) and InterfaceManagementViewModel
            // read these specific keys — a divergent shape leaves the screen
            // looking broken (red "Reticulum Status" card, "RNS Available: No",
            // empty interface list, every diagnostic line at its default). The
            // host-side fields (multicast/wake lock, health/monitor/maintenance
            // jobs) are :rns-host peripheral-manager state, not this backend's —
            // the kotlin backend hardcodes them false too.
            val running = runtime.isRunning
            val snapshot = snapshotReads.run(Unit) { readInterfaceStatsSnapshot() }
            val diagnostics = transportDiagnostics()
            linkedMapOf<String, Any>(
                "backend" to "python-chaquopy",
                "initialized" to running,
                "reticulum_available" to running,
                "storage_path" to (runtime.storagePath ?: ""),
                "transport_enabled" to (
                    snapshot.transportEnabled
                        ?: runCatching {
                            runtime.reticulumInstance?.callAttr("transport_enabled")
                                ?.toJava(Boolean::class.javaObjectType)
                        }.getOrNull()
                        ?: false
                ),
                "interfaces" to snapshot.interfaces,
                "path_table_size" to diagnostics.pathTableSize,
                "announce_table_size" to diagnostics.announceTableSize,
                "link_table_size" to diagnostics.linkTableSize,
                // Host-side peripheral state — owned by :rns-host's managers, not
                // the RNS backend. Hardcoded false/0 for parity with
                // NativeRnsBackendImpl, which does the same.
                "multicast_lock_held" to false,
                "wake_lock_held" to false,
                "heartbeat_age_seconds" to 0L,
                "health_check_running" to false,
                "network_monitor_running" to false,
                "maintenance_running" to false,
                "last_lock_refresh_age_seconds" to 0L,
                "failed_interface_count" to 0,
            )
        }

    override suspend fun getInterfaceStatusSnapshot(): List<Map<String, Any>> =
        snapshotReads.run(Unit) {
            pyCall { readInterfaceStatsSnapshot() }
        }.interfaces

    override suspend fun getFailedInterfaces(): List<FailedInterface> =
        pyCall {
            // Honest empty list: upstream RNS logs interface init failures but
            // keeps no queryable failed-interface registry — a failed interface
            // simply isn't appended to Transport.interfaces.
            // TODO(on-device): scrape RNS.logdest / a log handler to surface
            // init failures, or have event_bridge.py capture them.
            emptyList()
        }

    override suspend fun getInterfaceStats(interfaceName: String): Map<String, Any>? =
        interfaceStatsReads.run(interfaceName) {
            pyCall {
                if (isSharedClientInstance()) {
                    // A shared client must ask the owner once, then project the
                    // selected row locally. snapshotReads coalesces this with
                    // bulk status/diagnostic reads in the same generation.
                    val snapshot = snapshotReads.run(Unit) { readInterfaceStatsSnapshot() }
                    interfaceStatsFromSnapshot(snapshot.interfaces, interfaceName)
                } else {
                    // Embedded targeted reads stay narrow; the Python bridge
                    // adds direct current_*_speed values only when populated.
                    val json =
                        runtime.eventBridge
                            .callAttr("serialize_interface_stats", interfaceName)
                            .takeIfNotNone()
                            ?.toJava(String::class.javaObjectType)
                    targetedInterfaceStatsFromJson(interfaceName, json)
                }
            }
        }

    // ==================== RNode ====================

    override suspend fun reconnectRNodeInterface() {
        // Re-arm the live ColumbaRNodeInterface supervisors. They own the
        // BLE autoConnect/reconnect loop; restart_reconnect() clears the
        // pairing/hardware latches and wakes a parked backoff without touching
        // an online interface. Called by the UI's manual reconnect and by the
        // RNode companion device-presence event.
        pyCall {
            runtime.eventBridge.callAttr("reconnect_rnode_interfaces")
        }
    }

    override fun getRNodeRssi(): Int {
        // No python RNode interface in this cut — return the documented
        // noise-floor sentinel so the signal-strength UI needs no "absent" branch.
        return RNODE_RSSI_ABSENT
    }

    override suspend fun getRNodeBattery(): Int {
        // RNode battery is a KISS data-channel scalar (CMD_STAT_BAT 0x27) read
        // into ColumbaRNodeInterface.r_stat_bat by its read loop. The Python
        // event_bridge registry tracks live RNode interface objects, so this
        // read does not enumerate RNS.Transport.interfaces (zero interface
        // scans on TCP-only configurations). Returns RNODE_BATTERY_ABSENT (-1)
        // when there is no live RNode interface or no frame received yet.
        //
        // NOTE: this is a LIVE fetch; battery changes slowly, so callers poll
        // on a slow cadence while an RNode is present.
        return batteryReads.run(Unit) {
            pyCall {
                runCatching {
                    runtime.eventBridge
                        .callAttr("get_rnode_battery")
                        .takeIfNotNone()
                        ?.toJava(Int::class.javaObjectType)
                }.getOrNull() ?: RNODE_BATTERY_ABSENT
            }
        }
    }

    // ==================== BLE ====================

    override fun getBleConnectionDetails(): String =
        // Pull live details from the host-side bridge (wired via attachBleSource).
        // Falls back to the contract's empty-array value before wiring / on no peers.
        bleSource?.currentBleConnectionsJson() ?: EMPTY_JSON_ARRAY

    // ==================== Internal helpers ====================

    /** `RNS.Transport` — used statically by upstream RNS. */
    private fun transport(): PyObject =
        runtime.rnsModule["Transport"] ?: error("RNS.Transport not resolvable")

    private fun cleanupOrphanedInterfacesAfterReload(runtime: PythonRnsRuntime) {
        try {
            cleanupOrphanedInterfaces(runtime)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Orphaned interface cleanup failed after reload", e)
        }
    }

    private fun readInterfaceStatsSnapshot(): InterfaceStatsSnapshot {
        val json =
            runtime.eventBridge
                .callAttr("serialize_interface_stats_snapshot")
                .takeIfNotNone()
                ?.toJava(String::class.javaObjectType)
        return parseInterfaceStatsSnapshot(json)
            ?: error("Reticulum interface stats unavailable")
    }

    private fun transportDiagnostics(): TransportDiagnosticsSnapshot =
        if (isSharedClientInstance()) {
            readTransportDiagnosticsSnapshot()
        } else {
            val t = transport()
            TransportDiagnosticsSnapshot(
                pathTableSize = pyLen(t["path_table"]),
                announceTableSize = pyLen(t["announce_table"]),
                linkTableSize = pyLen(t["link_table"]),
            )
        }

    private fun readTransportDiagnosticsSnapshot(): TransportDiagnosticsSnapshot {
        val json =
            runtime.eventBridge
                .callAttr("serialize_transport_diagnostics")
                .takeIfNotNone()
                ?.toJava(String::class.javaObjectType)
        return parseTransportDiagnosticsSnapshot(json)
            ?: error("Reticulum transport diagnostics unavailable")
    }

    private fun isSharedClientInstance(): Boolean {
        val instance = runtime.reticulumInstance ?: return false
        return runCatching {
            instance.get("is_connected_to_shared_instance")?.toJava(Boolean::class.javaObjectType)
        }.getOrNull() != false
    }

    /**
     * The set of names of user-managed interfaces currently live in
     * `RNS.Transport.interfaces`.
     *
     * `RNS.Transport.interfaces` is keyed by `iface.name`, which for
     * user-declared interfaces is the config `[[section]]` name — the same key
     * the 1.5.5 `attach_interface` / `detach_interface` API takes. So this set
     * is directly comparable to the config-derived desired set in
     * [reloadInterfaces].
     *
     * We filter out RNS's internal `LocalServerInterface` / `LocalClientInterface`
     * (spawned when `share_instance = yes`) because:
     *  - the API hard-refuses to detach them (`_detach_interface` returns False
     *    for `LocalClientInterface` / `LocalServerInterface`), so they would only
     *    produce a spurious "detach -> False" log line;
     *  - they are not user interfaces and never appear in the config `[interfaces]`
     *    block, so including them would make `running - desired` carry names that
     *    are not real config sections.
     *
     * A failed read **propagates to the caller** rather than returning an empty
     * set. Treating an unknown live set as empty would be wrong: it would make
     * `running - desired` come out empty, so a disable/delete (whose config file
     * has already been rewritten without the interface) would have no name to
     * detach and would be silently skipped. Letting the error surface lets
     * [reloadInterfaces] turn it into an apply-failure, which the caller turns
     * into the "Apply & Restart" path.
     */
    private fun liveUserInterfaceNames(): Set<String> {
        val interfaces = transport()["interfaces"] ?: return emptySet()
        return runtime.python.builtins.callAttr("list", interfaces).asList()
            .mapNotNull { iface ->
                val pyClassName = runCatching {
                    runtime.python.builtins.callAttr("type", iface)["__name__"]?.toString()
                }.getOrNull()
                // The Local interfaces are RNS-internal; the attach/detach API
                // cannot manage them. Everything else is a user interface keyed
                // by its config section name.
                if (pyClassName == "LocalServerInterface" || pyClassName == "LocalClientInterface") {
                    null
                } else {
                    iface["name"]?.toString()
                }
            }
            .filter { it.isNotBlank() && it != "None" }
            .toSet()
    }


    /** `len(pyObj)` as Int — 0 on null/failure. */
    private fun pyLen(pyObj: PyObject?): Int =
        pyObj?.let {
            runCatching {
                runtime.python.builtins.callAttr("len", it).toJava(Int::class.javaObjectType)
            }.getOrNull()
        } ?: 0

}

/**
 * Detach and tear down spawned children whose parent object is no longer live.
 * This is an explicit embedded-owner lifecycle operation, never a stats read.
 * Shared clients and unknown owner state are skipped so local loopback
 * interfaces can never be mistaken for the remote owner's children.
 */
internal fun cleanupOrphanedInterfaces(runtime: PythonRnsRuntime) {
    val instance = runtime.reticulumInstance ?: return
    val sharedClient =
        runCatching {
            instance.get("is_connected_to_shared_instance")?.toJava(Boolean::class.javaObjectType)
        }.getOrNull()
    if (sharedClient != false) return

    val interfaces = runtime.rnsModule["Transport"]?.get("interfaces") ?: return
    val snapshot = runtime.python.builtins.callAttr("list", interfaces).asList()
    val liveIds = snapshot.mapNotNull { pythonObjectId(runtime, it) }.toSet()
    for (iface in snapshot) {
        val parent =
            runCatching {
                iface["parent_interface"]?.takeIf { it.toString() != "None" }
            }.getOrNull()
        val parentId = runCatching { parent?.let { pythonObjectId(runtime, it) } }.getOrNull()
        if (!isOrphanedSubInterface(parentId, liveIds)) continue
        val detached = runCatching { iface.callAttr("detach") }.isSuccess
        val tornDown = runCatching { iface.callAttr("teardown") }.isSuccess
        Log.w(
            "PythonRnsTransportAdmin",
            "Removed orphaned sub-interface (parent not live) — detached=$detached tornDown=$tornDown",
        )
    }
}

private fun pythonObjectId(
    runtime: PythonRnsRuntime,
    obj: PyObject,
): Long? =
    runCatching { runtime.python.builtins.callAttr("id", obj).toLong() }.getOrNull()

/** Build an access config only from the live instance which actually owns the shared server. */
internal fun sharedInstanceAccessConfig(instance: PyObject?): String? {
    val isHost = instance?.get("is_shared_instance")
        ?.toJava(Boolean::class.javaObjectType) ?: false
    val rpcKey =
        if (isHost) {
            instance.get("rpc_key")?.toJava(ByteArray::class.java)
        } else {
            null
        }
    return formatSharedInstanceAccessConfig(isHost, rpcKey)
}

/**
 * True when [parentId] is not one of [liveInterfaceIds] — the child is live but the
 * interface object that owns its driver is gone, so it can neither send nor receive.
 * Such rows are detached and torn down by `cleanupOrphanedInterfaces()` during
 * embedded lifecycle operations instead of being surfaced to the UI as online peers.
 */
internal fun isOrphanedSubInterface(
    parentId: Long?,
    liveInterfaceIds: Set<Long>,
): Boolean = parentId != null && parentId !in liveInterfaceIds

internal fun formatSharedInstanceAccessConfig(isHosting: Boolean, rpcKey: ByteArray?): String? {
    if (!isHosting || rpcKey == null || rpcKey.isEmpty()) return null
    val hexKey = HexCodec.encode(rpcKey)
    return """[reticulum]
  share_instance = yes
  shared_instance_type = tcp
  shared_instance_port = 37428
  instance_control_port = 37429
  rpc_key = $hexKey
"""
}

/**
 * Pure label-formatting half of the local-interface snapshot labels.
 * split out from the `PyObject` attribute reads so it can be unit-tested without a
 * live Python runtime.
 *
 * Mirrors RNS's own display handling: AF_UNIX socket paths are stored as
 * `"\u0000rns/<name>"` (abstract-socket leading null), and the null is stripped for
 * display exactly as `LocalInterface.__str__` does upstream (LocalInterface.py L497).
 */
internal fun formatLocalInterfaceLabel(
    pyClassName: String,
    bindPort: String?,
    socketPath: String?,
    targetIp: String?,
    targetPort: String?,
    rawName: String,
): Pair<String, String> =
    when (pyClassName) {
        "LocalServerInterface" -> {
            val cleanedSocketPath =
                socketPath
                    ?.replace("\u0000", "")
                    ?.takeUnless { it.isBlank() || it == "None" }
            val endpoint =
                when {
                    !cleanedSocketPath.isNullOrBlank() -> "unix:$cleanedSocketPath"
                    !bindPort.isNullOrBlank() && bindPort != "None" -> "TCP $bindPort"
                    else -> "TCP 37428" // shared_instance_port default
                }
            "Shared Instance @ $endpoint" to "Shared Instance (host)"
        }
        "LocalClientInterface" -> {
            val ip = targetIp?.takeUnless { it.isBlank() || it == "None" }
            val port = targetPort?.takeUnless { it.isBlank() || it == "None" }
            val endpoint =
                when {
                    ip != null && port != null -> "$ip:$port"
                    port != null -> "port $port"
                    else -> rawName
                }
            "Client @ $endpoint" to "Shared Instance (client)"
        }
        else -> rawName to rawName.substringBefore("[").trim()
    }

/**
 * Pure decision logic for the RNS 1.5.5 live interface hot-reload, split out of
 * [PythonRnsTransportAdmin.reloadInterfaces] so it can be unit-tested without a
 * live Python runtime.
 *
 * Given the live interface names, the desired (enabled) configs, and the baseline
 * of what the live stack currently reflects, it returns the three actions:
 *
 *  - [toDetach]: live but no longer desired.
 *  - [toAttach]: desired but not yet live.
 *  - [toReload]: present in both the live set and the desired set, but whose config
 *    differs from the baseline (a parameter edit such as host/port/passphrase).
 *
 * [toReload] is the behaviour the pre-1.5.5 name-only diff could not express: it
 * left every present interface untouched, so a parameter edit silently did nothing
 * and the caller had no way to surface a restart. A name that is live+desired but
 * absent from the baseline is treated as untouched (not reloaded) — without a
 * baseline we cannot know whether the live parameters match, and reloading an
 * unedited interface is churn, so the conservative choice is to leave it and let
 * the next baseline-advancing apply establish the reference.
 */
internal object LiveReloadPlan {
    data class Result(
        val toDetach: Set<String>,
        val toAttach: Set<String>,
        val toReload: Set<String>,
    )

    fun compute(
        running: Set<String>,
        desired: Map<String, InterfaceConfig>,
        baseline: Map<String, InterfaceConfig>,
    ): Result {
        val desiredNames = desired.keys
        // Detach only interfaces we ourselves started (in the baseline) that are
        // still live and no longer desired. Scoping to baseline∩running - desired
        // (rather than running - desired) keeps us from detaching RNS's auto-connected
        // discovered interfaces, which are live in Transport.interfaces but were never
        // user-configured (the kotlin backend's syncInterfaces only manages the
        // interfaces it started, for the same reason).
        val toDetach = (running.intersect(baseline.keys) - desiredNames).toSortedSet()
        val toAttach = (desiredNames - running).toSortedSet()
        val toReload = (desiredNames.intersect(running))
            .filter { name ->
                val base = baseline[name]
                base != null && base != desired[name]
            }
            .toSortedSet()
        return Result(toDetach, toAttach, toReload)
    }
}
