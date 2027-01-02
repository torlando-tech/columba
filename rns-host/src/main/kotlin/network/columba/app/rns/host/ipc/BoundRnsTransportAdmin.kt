package network.columba.app.rns.host.ipc

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.rns.api.model.DiscoveredInterface
import network.columba.app.rns.api.model.FailedInterface
import network.columba.app.rns.api.model.InterfaceConfig

/**
 * UI-side proxy that delegates every [RnsTransportAdmin] member to the
 * currently-bound [RnsBackend].
 *
 * Two non-suspend getters need special handling:
 * - [getRNodeRssi] / [getBleConnectionDetails] are synchronous Kotlin calls;
 *   the underlying [network.columba.app.rns.ipc.client.ClientRnsTransportAdmin]
 *   already caches their values from the observer flows, so we just pass
 *   through to whichever backend is currently bound and return the documented
 *   sentinel (-100 / `"[]"`) when no backend is bound yet.
 * - [setBatteryProfile] is non-suspend; fire-and-forget after awaiting bind.
 */
internal class BoundRnsTransportAdmin(
    private val backendFlow: StateFlow<RnsBackend?>,
    private val scope: CoroutineScope,
) : RnsTransportAdmin {
    private suspend fun awaitBound(): RnsBackend = backendFlow.filterNotNull().first()

    override fun setBatteryProfile(profile: BatteryProfile) {
        scope.launch { awaitBound().transportAdmin.setBatteryProfile(profile) }
    }

    override suspend fun reloadInterfaces(configs: List<InterfaceConfig>) {
        awaitBound().transportAdmin.reloadInterfaces(configs)
    }

    override suspend fun reloadInterfacesForNetwork(
        configs: List<InterfaceConfig>,
        networkToken: String,
        reloadAttemptId: Long,
    ) {
        awaitBound().transportAdmin.reloadInterfacesForNetwork(
            configs,
            networkToken,
            reloadAttemptId,
        )
    }

    override suspend fun notifyInterfaceReloadPending(reloadAttemptId: Long) {
        awaitBound().transportAdmin.notifyInterfaceReloadPending(reloadAttemptId)
    }

    override suspend fun notifyInterfaceReloadSkipped(
        networkToken: String,
        reloadAttemptId: Long,
        canceled: Boolean,
        error: Boolean,
    ) {
        awaitBound().transportAdmin.notifyInterfaceReloadSkipped(
            networkToken,
            reloadAttemptId,
            canceled,
            error,
        )
    }

    override suspend fun setDiscoveryEnabled(enabled: Boolean) {
        awaitBound().transportAdmin.setDiscoveryEnabled(enabled)
    }

    override suspend fun setAutoconnectLimit(count: Int) {
        awaitBound().transportAdmin.setAutoconnectLimit(count)
    }

    override suspend fun setAutoconnectIfacOnly(enabled: Boolean) {
        awaitBound().transportAdmin.setAutoconnectIfacOnly(enabled)
    }

    override suspend fun getDiscoveredInterfaces(): List<DiscoveredInterface> =
        awaitBound().transportAdmin.getDiscoveredInterfaces()

    override suspend fun isDiscoveryEnabled(): Boolean =
        awaitBound().transportAdmin.isDiscoveryEnabled()

    override suspend fun getAutoconnectedEndpoints(): Set<String> =
        awaitBound().transportAdmin.getAutoconnectedEndpoints()

    override suspend fun isSharedInstanceAvailable(): Boolean =
        awaitBound().transportAdmin.isSharedInstanceAvailable()

    override suspend fun isHostingSharedInstance(): Boolean =
        awaitBound().transportAdmin.isHostingSharedInstance()

    override suspend fun getSharedInstanceAccessConfig(): String? =
        awaitBound().transportAdmin.getSharedInstanceAccessConfig()

    override suspend fun getDebugInfo(): Map<String, Any> =
        awaitBound().transportAdmin.getDebugInfo()

    override suspend fun getInterfaceStatusSnapshot(): List<Map<String, Any>> =
        awaitBound().transportAdmin.getInterfaceStatusSnapshot()

    override suspend fun getFailedInterfaces(): List<FailedInterface> =
        awaitBound().transportAdmin.getFailedInterfaces()

    override suspend fun getInterfaceStats(interfaceName: String): Map<String, Any>? =
        awaitBound().transportAdmin.getInterfaceStats(interfaceName)

    override suspend fun reconnectRNodeInterface() {
        awaitBound().transportAdmin.reconnectRNodeInterface()
    }

    override fun getRNodeRssi(): Int = backendFlow.value?.transportAdmin?.getRNodeRssi() ?: -100

    override suspend fun getRNodeBattery(): Int =
        awaitBound().transportAdmin.getRNodeBattery()

    override val rnodeAvailableFlow: StateFlow<Boolean> =
        backendFlow
            .backendStateFlow(false) { it.transportAdmin.rnodeAvailableFlow }
            .stateIn(
                scope,
                SharingStarted.WhileSubscribed(
                    stopTimeoutMillis = 5_000,
                    replayExpirationMillis = 0,
                ),
                false,
            )

    override fun getBleConnectionDetails(): String =
        backendFlow.value?.transportAdmin?.getBleConnectionDetails() ?: "[]"

    override val interfaceStatusChanged: SharedFlow<Unit> =
        backendFlow
            .backendEventFlow { it.transportAdmin.interfaceStatusChanged }
            .shareIn(scope, SharingStarted.Eagerly, replay = 0)

    override val bleConnectionsFlow: SharedFlow<String> =
        backendFlow
            .backendEventFlow { it.transportAdmin.bleConnectionsFlow }
            .shareIn(scope, SharingStarted.Eagerly, replay = 0)

    override val debugInfoFlow: SharedFlow<String> =
        backendFlow
            .backendEventFlow { it.transportAdmin.debugInfoFlow }
            .shareIn(scope, SharingStarted.WhileSubscribed(5_000), replay = 0)

    // Providers replay their active backend's latest status/snapshot. The proxy
    // replay cache is generation-scoped: a null disconnect cancels A's provider
    // subscription and clears the cache so B cannot replay A's payload as its
    // current state, while a fresh provider still replays its own snapshot.
    override val interfaceStatusFlow: SharedFlow<String> =
        backendFlow.backendReplaySharedFlow(
            scope = scope,
            replay = 1,
            stopTimeoutMillis = 5_000,
        ) { backend -> backend.transportAdmin.interfaceStatusFlow }

    override val interfaceStatusSnapshotFlow: SharedFlow<String> =
        backendFlow.backendReplaySharedFlow(
            scope = scope,
            replay = 1,
            stopTimeoutMillis = 5_000,
        ) { backend -> backend.transportAdmin.interfaceStatusSnapshotFlow }

    override val reactionReceivedFlow: SharedFlow<String> =
        backendFlow
            .backendEventFlow { it.transportAdmin.reactionReceivedFlow }
            .shareIn(scope, SharingStarted.Eagerly, replay = 0)
}
