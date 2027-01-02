package network.columba.app.rns.host.di

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import network.columba.app.rns.host.binder.ReticulumServiceBinder
import network.columba.app.rns.host.manager.BleCoordinator
import network.columba.app.rns.host.manager.CurrentTransport
import network.columba.app.rns.host.manager.LockManager
import network.columba.app.rns.host.manager.NetworkChangeManager
import network.columba.app.rns.host.manager.ServiceNotificationManager
import network.columba.app.rns.host.persistence.ServicePersistenceManager
import network.columba.app.rns.host.persistence.ServiceSettingsAccessor
import network.columba.app.rns.host.state.ServiceState

/**
 * Manual dependency injection module for ReticulumService.
 *
 * Hilt doesn't work across process boundaries, and ReticulumService runs in
 * a separate :reticulum process. This module provides factory methods to
 * create and wire all service managers together.
 */
object ServiceModule {
    /**
     * Container holding all manager instances for the service.
     */
    data class ServiceManagers(
        val state: ServiceState,
        val lockManager: LockManager,
        val networkChangeManager: NetworkChangeManager,
        val notificationManager: ServiceNotificationManager,
        val bleCoordinator: BleCoordinator,
        val persistenceManager: ServicePersistenceManager,
        val settingsAccessor: ServiceSettingsAccessor,
    )

    /**
     * Create all managers with proper dependency wiring.
     *
     * @param context Service context
     * @param scope Coroutine scope for async operations
     * @param onNetworkChanged Callback after a default-network switch's capabilities are
     *   classified (network token + whether the transport class changed and the
     *   main-process observer must reload interfaces before the LXMF announce)
     * @param onTransportChanged Callback when the active transport class transitions (for
     *   per-interface network restriction enforcement). Fires only when the transport
     *   bucket actually changes, not on every capabilities update.
     * @param onNetworkLost Callback when the current default network disappears and is
     *   not superseded by a promoted replacement; invalidates outstanding network-change
     *   announce waits.
     * @return Container with all initialized managers
     */
    fun createManagers(
        context: Context,
        scope: CoroutineScope,
        onNetworkChanged: (networkToken: String, requiresInterfaceReload: Boolean) -> Unit =
            { _, _ -> },
        onTransportChanged: (CurrentTransport) -> Unit = {},
        onNetworkLost: (networkToken: String) -> Unit = {},
    ): ServiceManagers {
        val state = ServiceState()
        val lockManager = LockManager(context)
        val notificationManager = ServiceNotificationManager(context, state)
        val bleCoordinator = BleCoordinator(context)
        val settingsAccessor = ServiceSettingsAccessor(context)
        val persistenceManager = ServicePersistenceManager(context, scope, settingsAccessor)
        val networkChangeManager =
            NetworkChangeManager(
                context = context,
                lockManager = lockManager,
                onNetworkChanged = onNetworkChanged,
                onTransportChanged = onTransportChanged,
                onNetworkLost = onNetworkLost,
            )

        return ServiceManagers(
            state = state,
            lockManager = lockManager,
            networkChangeManager = networkChangeManager,
            notificationManager = notificationManager,
            bleCoordinator = bleCoordinator,
            persistenceManager = persistenceManager,
            settingsAccessor = settingsAccessor,
        )
    }

    /**
     * Create the local shutdown binder for ReticulumService's ACTION_STOP path.
     */
    fun createBinder(
        onShutdown: () -> Unit,
    ): ReticulumServiceBinder =
        ReticulumServiceBinder(
            onShutdown = onShutdown,
        )
}
