package network.columba.app.rns.host

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.call.CallLifecycleRecorder
import network.columba.app.rns.backend.py.ChaquopyRnsBackend
import network.columba.app.rns.backend.py.PythonRnsTransportAdmin
import network.columba.app.rns.host.ble.bridge.KotlinBLEBridge
import network.columba.app.rns.host.di.LocalBackend
import network.columba.app.rns.host.di.ServiceDatabaseProvider
import network.columba.app.rns.host.persistence.CallsFromContactsGate
import network.columba.app.rns.host.persistence.ServiceSettingsAccessor
import network.columba.app.rns.host.rnode.KotlinRNodeBridge
import network.columba.app.rns.host.rnode.RNodeOnlineStatusListener
import network.columba.app.rns.host.usb.KotlinUSBBridge
import tech.torlando.lxst.core.CallCoordinator
import javax.inject.Singleton

/**
 * Python-flavor backend wiring for `:rns-host`.
 *
 * Active when the `rnsImpl=pythonBackend` flavor resolves. Provides
 * [ChaquopyRnsBackend] under [LocalBackend] qualifier into the Hilt graph.
 *
 * The [CallCoordinator] is constructed here (this module *is* on the
 * `NoCallCoordinatorGetInstanceOutsideHost` Detekt allowlist) and passed into
 * [ChaquopyRnsBackend] — `:rns-backend-py` itself never calls `getInstance()`.
 *
 * [PythonNetworkTransport] + [PythonCallManager] are also provided so the LXST
 * voice path is compile-wired and has a clear injection point.
 *
 * A.10: this module no longer provides the unqualified
 * [network.columba.app.rns.api.RnsBackend] binding or the six sub-interface
 * extractors. Those moved to
 * [network.columba.app.rns.host.di.ProcessAwareBackendModule], which decides
 * per process whether to resolve this local backend (in `:reticulum`) or
 * return a [network.columba.app.rns.host.ipc.BoundRnsBackend] AIDL proxy
 * (in UI / test). Constructing `ChaquopyRnsBackend` is what loads CPython
 * and binds sockets — confining that work to `:reticulum` is the entire
 * point of the process split.
 *
 * Eager `PythonCallManager` construction is preserved via the
 * [eagerCallManager] parameter on [provideLocalRnsBackend]: the call-manager
 * init block subscribes to backend-status updates, and we want that
 * subscription wired before `runtime.start()` flips status to READY.
 */
@Module
@InstallIn(SingletonComponent::class)
object HostBackendModule {
    @Provides
    @Singleton
    fun provideCallCoordinator(): CallCoordinator = CallCoordinator.getInstance()

    @Provides
    @Singleton
    fun provideChaquopyRnsBackend(
        @ApplicationContext context: Context,
        callCoordinator: CallCoordinator,
    ): ChaquopyRnsBackend =
        ChaquopyRnsBackend(
            appContext = context,
            callCoordinator = callCoordinator,
            // Durable block authority -> LXMF router. PythonRnsCore.initialize
            // reads this inside its block-state lock and applies the ignores
            // before delivery callbacks are wired. The lambda executes only in
            // the :reticulum process (this module is never resolved in UI),
            // where ServiceDatabaseProvider is the shared DB handle.
            blockedDestinationsProvider = {
                val database = ServiceDatabaseProvider.getDatabase(context)
                val activeIdentityHash =
                    database.localIdentityDao().getActiveIdentitySync()?.identityHash
                activeIdentityHash?.let {
                    database.blockedPeerDao().getBlockedPeerHashes(it).toSet()
                } ?: emptySet<String>()
            },
        ).also {
            // The bundled AndroidBLE custom interface (deployed by
            // event_bridge.deploy_bundled_interfaces) reaches into Kotlin via
            // event_bridge.get_ble_bridge() at driver-start time. Stash the
            // singleton here so PythonRnsRuntime.start can forward it before
            // Reticulum() is constructed. KotlinBLEBridge.getInstance is
            // process-singleton and idempotent — same instance the rest of
            // the host uses (BleCoordinator, BleStatusRepository).
            val bleBridge = KotlinBLEBridge.getInstance(context)
            it.runtime.bleBridge = bleBridge

            // Surface live BLE peer connections to the Network Status "BLE
            // Connections" card. KotlinBLEBridge implements the rns-api
            // BleConnectionSource seam; the python transport-admin observes +
            // pulls it and republishes over the AIDL bleConnectionsFlow /
            // getBleConnectionDetails() surface the UI repository consumes.
            (it.transportAdmin as? PythonRnsTransportAdmin)?.attachBleSource(bleBridge)

            // Round 2 RNode: ColumbaRNodeInterface bridges to two singletons.
            //   • KotlinRNodeBridge — Bluetooth Classic (SPP) + BLE GATT
            //     paths, both implemented on top of Android Bluetooth APIs.
            //   • KotlinUSBBridge   — USB-serial path (mik3y usb-serial-for-
            //     android) used when an RNode is plugged in over USB.
            // Both are process-singletons that other host components (BLE
            // coordinator, USB flasher, etc.) already consume, so we hand
            // those same instances to Python rather than constructing
            // duplicates. PythonRnsRuntime.start forwards them via
            // event_bridge.set_rnode_bridge + usb_bridge.set_usb_bridge
            // before Reticulum() constructs the bundled interface.
            val rnodeBridge = KotlinRNodeBridge.getInstance(context)
            it.runtime.rnodeHostBridge = rnodeBridge
            val transportAdmin = it.transportAdmin as? PythonRnsTransportAdmin
            rnodeBridge.addOnlineStatusListener(
                object : RNodeOnlineStatusListener {
                    override fun onRNodeOnlineStatusChanged(isOnline: Boolean, interfaceName: String) {
                        transportAdmin?.publishRNodeOnlineStatus(interfaceName, isOnline)
                    }
                },
            )
            it.runtime.usbBridge = KotlinUSBBridge.getInstance(context)
        }

    @Provides
    @Singleton
    fun providePythonNetworkTransport(backend: ChaquopyRnsBackend): PythonNetworkTransport =
        PythonNetworkTransport(backend.runtime)

    /** Eager-constructed so the backend-READY observer in its init block is subscribed in time. */
    @Provides
    @Singleton
    fun providePythonCallManager(
        @ApplicationContext context: Context,
        backend: ChaquopyRnsBackend,
        transport: PythonNetworkTransport,
        callLifecycleRecorder: CallLifecycleRecorder,
        callCoordinator: CallCoordinator,
        settingsAccessor: ServiceSettingsAccessor,
        contactsGate: CallsFromContactsGate,
    ): PythonCallManager =
        PythonCallManager(
            context = context,
            backend = backend,
            transport = transport,
            recorder = callLifecycleRecorder,
            callCoordinator = callCoordinator,
            settingsAccessor = settingsAccessor,
            contactsGate = contactsGate,
        )

    /**
     * Flavor-local [RnsBackend] view of [ChaquopyRnsBackend]. [LocalBackend]
     * qualifier disambiguates from the process-aware unqualified
     * [RnsBackend] binding in
     * [network.columba.app.rns.host.di.ProcessAwareBackendModule].
     *
     * The [eagerCallManager] dependency is intentional — it forces
     * [PythonCallManager] construction (and its init-time backend-status
     * observer registration) BEFORE the backend completes initialization.
     */
    @Provides
    @Singleton
    @LocalBackend
    fun provideLocalRnsBackend(
        backend: ChaquopyRnsBackend,
        @Suppress("UNUSED_PARAMETER") eagerCallManager: PythonCallManager,
    ): RnsBackend = backend
}
