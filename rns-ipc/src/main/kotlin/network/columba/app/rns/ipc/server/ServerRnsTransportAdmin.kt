package network.columba.app.rns.ipc.server

import android.os.Bundle
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.rns.ipc.BundleKeys
import network.columba.app.rns.ipc.IRnsTransportAdmin
import network.columba.app.rns.ipc.callback.IRnsBoolCallback
import network.columba.app.rns.ipc.callback.IRnsBoolEventCallback
import network.columba.app.rns.ipc.callback.IRnsIntCallback
import network.columba.app.rns.ipc.callback.IRnsResultCallback
import network.columba.app.rns.ipc.callback.IRnsStringCallback
import network.columba.app.rns.ipc.callback.IRnsStringEventCallback
import network.columba.app.rns.ipc.callback.IRnsStringListCallback
import network.columba.app.rns.ipc.callback.IRnsUnitEventCallback
import network.columba.app.rns.ipc.toBundle

internal class ServerRnsTransportAdmin(
    private val impl: RnsTransportAdmin,
    private val scope: CoroutineScope,
    private val onReloadStarted: (String, Long) -> Unit = { _, _ -> },
    private val onReloadFinished: (String, Long) -> Unit = { _, _ -> },
    private val onReloadSkipped: (String, Long, Boolean, Boolean) -> Unit = { _, _, _, _ -> },
    private val onReloadPending: (Long) -> Unit = {},
) : IRnsTransportAdmin.Stub() {
    // Network-transition reloads share one backend stack: serialize their
    // execution so the newest observer attempt applies interfaces last, and
    // drop or cancel older attempts once a newer attempt id is known.
    // Canceled or failed skips advance the latest attempt id and record the
    // terminal attempt id so a late reload request for that same attempt is
    // dropped instead of starting a stale reload after cancellation. An
    // ordinary same-bucket skip must not supersede pending reload work: it can
    // report one before an earlier transport reload reaches the service.
    private val networkReloadMutex = Mutex()
    private val latestNetworkReloadAttemptId = AtomicLong(Long.MIN_VALUE)
    private val latestTerminalReloadAttemptId = AtomicLong(Long.MIN_VALUE)
    private val interfaceStatusChangedHub = ObserverHub<Unit, IRnsUnitEventCallback>(
        scope = scope,
        upstream = { impl.interfaceStatusChanged },
        callbackBinder = { it.asBinder() },
        emit = { cb, _ -> cb.onEvent() },
    )
    private val bleHub = stringHub(scope) { impl.bleConnectionsFlow }
    private val debugHub = stringHub(scope) { impl.debugInfoFlow }
    private val ifStatusHub = stringHub(scope) { impl.interfaceStatusFlow }
    private val interfaceStatusSnapshotHub = stringHub(scope) { impl.interfaceStatusSnapshotFlow }
    private val rnodeAvailableHub =
        ObserverHub<Boolean, IRnsBoolEventCallback>(
            scope = scope,
            upstream = { impl.rnodeAvailableFlow },
            callbackBinder = { it.asBinder() },
            emit = { cb, available -> cb.onBool(available) },
        )
    private val reactionHub = stringHub(scope) { impl.reactionReceivedFlow }

    override fun setBatteryProfile(profile: BatteryProfile) {
        // Fire-and-forget; errors logged on host (no callback per the AIDL contract).
        runCatching { impl.setBatteryProfile(profile) }
    }

    override fun reloadInterfaces(configs: MutableList<InterfaceConfig>, cb: IRnsResultCallback) =
        dispatch(cb, scope) {
            impl.reloadInterfaces(configs)
            Bundle.EMPTY
        }

    override fun reloadInterfacesForNetwork(
        configs: MutableList<InterfaceConfig>,
        networkToken: String,
        reloadAttemptId: Long,
        cb: IRnsResultCallback,
    ) {
        latestNetworkReloadAttemptId.updateAndGet { maxOf(it, reloadAttemptId) }
        dispatch(cb, scope) {
            val superseded =
                reloadAttemptId < latestNetworkReloadAttemptId.get() ||
                    reloadAttemptId <= latestTerminalReloadAttemptId.get()
            if (superseded) {
                onReloadSkipped(networkToken, reloadAttemptId, true, false)
                Bundle.EMPTY
            } else {
                networkReloadMutex.withLock {
                    if (reloadAttemptId < latestNetworkReloadAttemptId.get() ||
                        reloadAttemptId <= latestTerminalReloadAttemptId.get()
                    ) {
                        onReloadSkipped(networkToken, reloadAttemptId, true, false)
                        Bundle.EMPTY
                    } else {
                        onReloadStarted(networkToken, reloadAttemptId)
                        try {
                            impl.reloadInterfaces(configs)
                            Bundle.EMPTY
                        } finally {
                            if (reloadAttemptId < latestNetworkReloadAttemptId.get()) {
                                onReloadSkipped(networkToken, reloadAttemptId, true, false)
                            }
                            onReloadFinished(networkToken, reloadAttemptId)
                        }
                    }
                }
            }
        }
    }

    override fun notifyInterfaceReloadPending(reloadAttemptId: Long) {
        onReloadPending(reloadAttemptId)
    }

    override fun notifyInterfaceReloadSkipped(
        networkToken: String,
        reloadAttemptId: Long,
        canceled: Boolean,
        error: Boolean,
    ) {
        if (canceled || error) {
            latestNetworkReloadAttemptId.updateAndGet { maxOf(it, reloadAttemptId) }
            latestTerminalReloadAttemptId.updateAndGet { maxOf(it, reloadAttemptId) }
        }
        onReloadSkipped(networkToken, reloadAttemptId, canceled, error)
    }

    override fun setDiscoveryEnabled(enabled: Boolean, cb: IRnsResultCallback) =
        dispatch(cb, scope) { impl.setDiscoveryEnabled(enabled); Bundle.EMPTY }

    override fun setAutoconnectLimit(count: Int, cb: IRnsResultCallback) =
        dispatch(cb, scope) { impl.setAutoconnectLimit(count); Bundle.EMPTY }

    override fun setAutoconnectIfacOnly(enabled: Boolean, cb: IRnsResultCallback) =
        dispatch(cb, scope) { impl.setAutoconnectIfacOnly(enabled); Bundle.EMPTY }

    override fun getDiscoveredInterfaces(cb: IRnsResultCallback) = dispatch(cb, scope) {
        Bundle().apply {
            putParcelableArrayList(BundleKeys.INTERFACES, ArrayList(impl.getDiscoveredInterfaces()))
        }
    }

    override fun isDiscoveryEnabled(cb: IRnsBoolCallback) = dispatchBool(cb, scope) {
        impl.isDiscoveryEnabled()
    }

    override fun getAutoconnectedEndpoints(cb: IRnsStringListCallback) = dispatchStringList(cb, scope) {
        impl.getAutoconnectedEndpoints().toList()
    }

    override fun isSharedInstanceAvailable(cb: IRnsBoolCallback) = dispatchBool(cb, scope) {
        impl.isSharedInstanceAvailable()
    }

    override fun isHostingSharedInstance(cb: IRnsBoolCallback) = dispatchBool(cb, scope) {
        impl.isHostingSharedInstance()
    }

    override fun getSharedInstanceAccessConfig(cb: IRnsStringCallback) = dispatchNullableString(cb, scope) {
        impl.getSharedInstanceAccessConfig()
    }

    override fun getDebugInfo(cb: IRnsResultCallback) = dispatch(cb, scope) {
        impl.getDebugInfo().toBundle()
    }

    override fun getInterfaceStatusSnapshot(cb: IRnsResultCallback) = dispatch(cb, scope) {
        Bundle().apply {
            putParcelableArrayList(
                BundleKeys.INTERFACE_STATUS_SNAPSHOT,
                ArrayList(impl.getInterfaceStatusSnapshot().map { it.toBundle() }),
            )
        }
    }

    override fun getFailedInterfaces(cb: IRnsResultCallback) = dispatch(cb, scope) {
        Bundle().apply {
            putParcelableArrayList(BundleKeys.INTERFACES, ArrayList(impl.getFailedInterfaces()))
        }
    }

    override fun getInterfaceStats(interfaceName: String, cb: IRnsResultCallback) = dispatch(cb, scope) {
        val stats = impl.getInterfaceStats(interfaceName)
        if (stats == null) {
            Bundle().apply { putBoolean(BundleKeys.HAS_STATS, false) }
        } else {
            stats.toBundle().apply { putBoolean(BundleKeys.HAS_STATS, true) }
        }
    }

    override fun reconnectRNodeInterface(cb: IRnsResultCallback) =
        dispatch(cb, scope) { impl.reconnectRNodeInterface(); Bundle.EMPTY }

    override fun getRNodeRssi(cb: IRnsIntCallback) = dispatchNullableInt(cb, scope) {
        // The Kotlin contract returns Int (default -100); marshal as
        // hasValue=true on every call so the client cache always updates.
        impl.getRNodeRssi()
    }

    // Live fetch: `impl.getRNodeBattery()` is `suspend` and re-reads on every
    // call, so the dispatch block runs the current backend value.
    override fun getRNodeBattery(cb: IRnsIntCallback) = dispatchNullableInt(cb, scope) {
        impl.getRNodeBattery()
    }

    override fun getBleConnectionDetails(cb: IRnsStringCallback) = dispatchNullableString(cb, scope) {
        impl.getBleConnectionDetails()
    }

    override fun registerInterfaceStatusChangedObserver(cb: IRnsUnitEventCallback) =
        interfaceStatusChangedHub.registerObserver(cb)
    override fun unregisterInterfaceStatusChangedObserver(cb: IRnsUnitEventCallback) =
        interfaceStatusChangedHub.unregisterObserver(cb)

    override fun registerBleConnectionsObserver(cb: IRnsStringEventCallback) = bleHub.registerObserver(cb)
    override fun unregisterBleConnectionsObserver(cb: IRnsStringEventCallback) = bleHub.unregisterObserver(cb)

    override fun registerDebugInfoObserver(cb: IRnsStringEventCallback) = debugHub.registerObserver(cb)
    override fun unregisterDebugInfoObserver(cb: IRnsStringEventCallback) = debugHub.unregisterObserver(cb)

    override fun registerInterfaceStatusObserver(
        cb: IRnsStringEventCallback,
        readyCb: IRnsUnitEventCallback,
    ) {
        ifStatusHub.registerObserver(cb)
        readyCb.onEvent()
    }
    override fun unregisterInterfaceStatusObserver(cb: IRnsStringEventCallback) = ifStatusHub.unregisterObserver(cb)

    override fun registerInterfaceStatusSnapshotObserver(cb: IRnsStringEventCallback) =
        interfaceStatusSnapshotHub.registerObserver(cb)
    override fun unregisterInterfaceStatusSnapshotObserver(cb: IRnsStringEventCallback) =
        interfaceStatusSnapshotHub.unregisterObserver(cb)

    override fun registerRNodeAvailableObserver(cb: IRnsBoolEventCallback) = rnodeAvailableHub.registerObserver(cb)
    override fun unregisterRNodeAvailableObserver(cb: IRnsBoolEventCallback) =
        rnodeAvailableHub.unregisterObserver(cb)

    override fun registerReactionReceivedObserver(cb: IRnsStringEventCallback) = reactionHub.registerObserver(cb)
    override fun unregisterReactionReceivedObserver(cb: IRnsStringEventCallback) = reactionHub.unregisterObserver(cb)
}

private fun stringHub(
    scope: CoroutineScope,
    upstream: () -> kotlinx.coroutines.flow.Flow<String>,
): ObserverHub<String, IRnsStringEventCallback> =
    ObserverHub(
        scope = scope,
        upstream = upstream,
        callbackBinder = { it.asBinder() },
        emit = { cb, value -> cb.onString(value) },
    )
