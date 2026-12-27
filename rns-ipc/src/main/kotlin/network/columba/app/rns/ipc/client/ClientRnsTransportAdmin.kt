package network.columba.app.rns.ipc.client

import android.os.Bundle
import android.os.RemoteException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.rns.api.model.DiscoveredInterface
import network.columba.app.rns.api.model.FailedInterface
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.rns.ipc.BundleKeys
import network.columba.app.rns.ipc.IRnsTransportAdmin
import network.columba.app.rns.ipc.callback.IRnsBoolEventCallback
import network.columba.app.rns.ipc.callback.IRnsStringEventCallback
import network.columba.app.rns.ipc.callback.IRnsUnitEventCallback
import network.columba.app.rns.ipc.toAnyMap

internal class ClientRnsTransportAdmin(
    private val remote: IRnsTransportAdmin,
    private val scope: CoroutineScope,
) : RnsTransportAdmin {
    override fun setBatteryProfile(profile: BatteryProfile) {
        // Fire-and-forget on the Kotlin side; errors logged on host.
        runCatching { remote.setBatteryProfile(profile) }
    }

    override suspend fun reloadInterfaces(configs: List<InterfaceConfig>) {
        awaitResult { cb -> remote.reloadInterfaces(configs, cb) }
    }

    override suspend fun reloadInterfacesForNetwork(
        configs: List<InterfaceConfig>,
        networkToken: String,
        reloadAttemptId: Long,
    ) {
        awaitResult { cb ->
            remote.reloadInterfacesForNetwork(configs, networkToken, reloadAttemptId, cb)
        }
    }

    override suspend fun notifyInterfaceReloadPending(reloadAttemptId: Long) {
        remote.notifyInterfaceReloadPending(reloadAttemptId)
    }

    override suspend fun notifyInterfaceReloadSkipped(
        networkToken: String,
        reloadAttemptId: Long,
        canceled: Boolean,
        error: Boolean,
    ) {
        remote.notifyInterfaceReloadSkipped(networkToken, reloadAttemptId, canceled, error)
    }

    override suspend fun setDiscoveryEnabled(enabled: Boolean) {
        awaitResult { cb -> remote.setDiscoveryEnabled(enabled, cb) }
    }

    override suspend fun setAutoconnectLimit(count: Int) {
        awaitResult { cb -> remote.setAutoconnectLimit(count, cb) }
    }

    override suspend fun setAutoconnectIfacOnly(enabled: Boolean) {
        awaitResult { cb -> remote.setAutoconnectIfacOnly(enabled, cb) }
    }

    override suspend fun getDiscoveredInterfaces(): List<DiscoveredInterface> {
        val bundle = awaitResult { cb -> remote.getDiscoveredInterfaces(cb) }
        bundle.classLoader = DiscoveredInterface::class.java.classLoader
        @Suppress("DEPRECATION")
        return bundle.getParcelableArrayList<DiscoveredInterface>(BundleKeys.INTERFACES).orEmpty()
    }

    override suspend fun isDiscoveryEnabled(): Boolean =
        awaitBool { cb -> remote.isDiscoveryEnabled(cb) }

    override suspend fun getAutoconnectedEndpoints(): Set<String> =
        awaitStringList { cb -> remote.getAutoconnectedEndpoints(cb) }.toSet()

    override suspend fun isSharedInstanceAvailable(): Boolean =
        awaitBool { cb -> remote.isSharedInstanceAvailable(cb) }

    override suspend fun isHostingSharedInstance(): Boolean =
        awaitBool { cb -> remote.isHostingSharedInstance(cb) }

    override suspend fun getSharedInstanceAccessConfig(): String? =
        awaitNullableString { cb -> remote.getSharedInstanceAccessConfig(cb) }

    override suspend fun getDebugInfo(): Map<String, Any> {
        val bundle = awaitResult { cb -> remote.getDebugInfo(cb) }
        return bundle.toAnyMap()
    }

    override suspend fun getInterfaceStatusSnapshot(): List<Map<String, Any>> {
        val bundle = awaitResult { cb -> remote.getInterfaceStatusSnapshot(cb) }
        @Suppress("DEPRECATION")
        val rows = bundle.getParcelableArrayList<Bundle>(BundleKeys.INTERFACE_STATUS_SNAPSHOT).orEmpty()
        return rows.map { it.toAnyMap() }
    }

    override suspend fun getFailedInterfaces(): List<FailedInterface> {
        val bundle = awaitResult { cb -> remote.getFailedInterfaces(cb) }
        bundle.classLoader = FailedInterface::class.java.classLoader
        @Suppress("DEPRECATION")
        return bundle.getParcelableArrayList<FailedInterface>(BundleKeys.INTERFACES).orEmpty()
    }

    override suspend fun getInterfaceStats(interfaceName: String): Map<String, Any>? {
        val bundle = awaitResult { cb -> remote.getInterfaceStats(interfaceName, cb) }
        if (!bundle.getBoolean(BundleKeys.HAS_STATS, false)) return null
        return bundle.toAnyMap(skip = setOf(BundleKeys.HAS_STATS))
    }

    override suspend fun reconnectRNodeInterface() {
        awaitResult { cb -> remote.reconnectRNodeInterface(cb) }
    }

    // getRNodeRssi is non-suspend on the Kotlin side but oneway across AIDL.
    // Cache the most recent value seeded from the once-on-init fetch and
    // refreshed via the interface-status observer (which fires whenever RSSI
    // changes meaningfully). -100 is the noise-floor sentinel until the first
    // observer event or snapshot fetch lands.
    @Volatile private var lastRssi: Int = -100

    override fun getRNodeRssi(): Int = lastRssi

    // Battery is a LIVE value: fresh AIDL round-trip per call. The stats screen
    // polls at 1s and the notification poller at ~15s, so a bind-time cache
    // (the getRNodeRssi pattern) would be wrong. -1 when absent / on error.
    override suspend fun getRNodeBattery(): Int =
        runCatching {
            awaitNullableInt { cb -> remote.getRNodeBattery(cb) } ?: -1
        }.getOrDefault(-1)

    override val rnodeAvailableFlow: StateFlow<Boolean> =
        boolEventFlow(
            register = { remote.registerRNodeAvailableObserver(it) },
            unregister = { remote.unregisterRNodeAvailableObserver(it) },
        ).stateIn(scope, SharingStarted.WhileSubscribed(5_000), false)

    // getBleConnectionDetails is also non-suspend on the Kotlin side. Same
    // observer-cache trick — the BLE connections SharedFlow emits the same
    // JSON snapshot whenever peers connect/disconnect, so caching covers the
    // "current peers" question without per-call IPC.
    @Volatile private var lastBleConnections: String = "[]"

    override fun getBleConnectionDetails(): String = lastBleConnections

    private val interfaceStatusChangedShared = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    private val bleConnectionsShared = MutableSharedFlow<String>(extraBufferCapacity = 32)
    private val debugInfoState: SharedFlow<String> =
        stringEventFlow(
            register = { remote.registerDebugInfoObserver(it) },
            unregister = { remote.unregisterDebugInfoObserver(it) },
        ).shareIn(scope, SharingStarted.WhileSubscribed(5_000), replay = 0)
    private val interfaceStatusState: SharedFlow<String> =
        stringEventFlow(
            register = { cb -> remote.registerInterfaceStatusObserver(cb, noopUnitCallback()) },
            unregister = { remote.unregisterInterfaceStatusObserver(it) },
        ).shareIn(scope, SharingStarted.WhileSubscribed(5_000), replay = 1)
    private val interfaceStatusSnapshotState: SharedFlow<String> =
        stringEventFlow(
            register = { remote.registerInterfaceStatusSnapshotObserver(it) },
            unregister = { remote.unregisterInterfaceStatusSnapshotObserver(it) },
        ).shareIn(scope, SharingStarted.WhileSubscribed(5_000), replay = 1)
    private val interfaceStatusReady = CompletableDeferred<Unit>()
    private val reactionReceivedShared = MutableSharedFlow<String>(extraBufferCapacity = 32)

    init {
        callbackFlow<Unit> {
            val cb = object : IRnsUnitEventCallback.Stub() { override fun onEvent() { trySend(Unit) } }
            if (!registerObserverOrClose { remote.registerInterfaceStatusChangedObserver(cb) }) return@callbackFlow
            awaitClose { runCatching { remote.unregisterInterfaceStatusChangedObserver(cb) } }
        }.onEach { interfaceStatusChangedShared.emit(it) }.launchIn(scope)

        stringEventFlow(
            register = { remote.registerBleConnectionsObserver(it) },
            unregister = { remote.unregisterBleConnectionsObserver(it) },
        ).onEach { lastBleConnections = it; bleConnectionsShared.emit(it) }.launchIn(scope)

        // Register once so the bound service reports readiness for reconnect
        // flows, then release the observer. Presentation-only status observers
        // are launched lazily by interfaceStatusState when a screen subscribes.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val probeCb = object : IRnsStringEventCallback.Stub() {
                override fun onString(value: String?) = Unit
            }
            val readyCb = object : IRnsUnitEventCallback.Stub() {
                override fun onEvent() {
                    interfaceStatusReady.complete(Unit)
                }
            }
            try {
                remote.registerInterfaceStatusObserver(probeCb, readyCb)
                runCatching { remote.unregisterInterfaceStatusObserver(probeCb) }
            } catch (e: RemoteException) {
                if (!interfaceStatusReady.isCompleted) {
                    interfaceStatusReady.completeExceptionally(remoteToRnsException(e))
                }
            }
        }

        stringEventFlow(
            register = { remote.registerReactionReceivedObserver(it) },
            unregister = { remote.unregisterReactionReceivedObserver(it) },
        ).onEach { reactionReceivedShared.emit(it) }.launchIn(scope)

        scope.launch {
            runCatching { lastRssi = awaitNullableInt { cb -> remote.getRNodeRssi(cb) } ?: -100 }
            runCatching {
                val ble = awaitNullableString { cb -> remote.getBleConnectionDetails(cb) }
                if (ble != null) lastBleConnections = ble
            }
        }
    }

    private fun stringEventFlow(
        register: (IRnsStringEventCallback) -> Unit,
        unregister: (IRnsStringEventCallback) -> Unit,
    ): Flow<String> = callbackFlow {
        val cb = object : IRnsStringEventCallback.Stub() {
            override fun onString(value: String?) { if (value != null) trySend(value) }
        }
        if (!registerObserverOrClose { register(cb) }) return@callbackFlow
        awaitClose { runCatching { unregister(cb) } }
    }

    private fun noopUnitCallback(): IRnsUnitEventCallback =
        object : IRnsUnitEventCallback.Stub() {
            override fun onEvent() = Unit
        }

    private fun boolEventFlow(
        register: (IRnsBoolEventCallback) -> Unit,
        unregister: (IRnsBoolEventCallback) -> Unit,
    ): Flow<Boolean> =
        callbackFlow {
            val cb = object : IRnsBoolEventCallback.Stub() {
                override fun onBool(value: Boolean) {
                    trySend(value)
                }
            }
            if (!registerObserverOrClose { register(cb) }) return@callbackFlow
            awaitClose { runCatching { unregister(cb) } }
        }

    internal suspend fun awaitInterfaceStatusReady() {
        interfaceStatusReady.await()
    }

    override val interfaceStatusChanged: SharedFlow<Unit> get() = interfaceStatusChangedShared.asSharedFlow()
    override val bleConnectionsFlow: SharedFlow<String> get() = bleConnectionsShared.asSharedFlow()
    override val debugInfoFlow: SharedFlow<String> get() = debugInfoState
    override val interfaceStatusFlow: SharedFlow<String> get() = interfaceStatusState
    override val interfaceStatusSnapshotFlow: SharedFlow<String> get() = interfaceStatusSnapshotState
    override val reactionReceivedFlow: SharedFlow<String> get() = reactionReceivedShared.asSharedFlow()
}
