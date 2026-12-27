package network.columba.app.service.manager

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import network.columba.app.repository.InterfaceRepository
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.host.manager.CurrentTransport
import network.columba.app.rns.host.manager.currentTransportOf
import network.columba.app.rns.host.manager.filterByTransport
import network.columba.app.rns.host.manager.lossNetworkToken
import network.columba.app.rns.host.manager.networkToken
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Main-process observer of the device's transport class. When the transport changes
 * (Wi-Fi/Ethernet ↔ cellular ↔ none), re-applies the per-interface network restriction
 * and asks the native stack to reload the resulting subset.
 *
 * Lives in the main process — `:reticulum`'s `NetworkChangeManager` cannot reach the
 * Hilt-injected `InterfaceRepository`, and `RnsTransportAdmin.reloadInterfaces` is
 * called from this side anyway. Each Android process gets its own `NetworkCallback`
 * delivery, so observing here is independent of the service-side observer.
 *
 * Idle until `start()`. The first capability update after `start()` is treated as a
 * transition (so an app that boots on cellular with a wifi-only AutoInterface drops
 * the AutoInterface immediately, not on the first carrier change). After init the
 * filter only fires on actual transport changes — same-bucket capability updates are
 * coalesced.
 */
@Singleton
class InterfaceTransportObserver
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val interfaceRepository: InterfaceRepository,
        private val transportAdmin: RnsTransportAdmin,
    ) {
        companion object {
            private const val TAG = "InterfaceTransportObserver"
        }

        private val connectivityManager: ConnectivityManager by lazy {
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        }

        private var callback: ConnectivityManager.NetworkCallback? = null
        private var currentDefaultNetwork: Network? = null

        @Volatile
        private var lastTransport: CurrentTransport? = null

        @Volatile
        private var reloadJob: Job? = null

    @Volatile
    private var activeReloadToken: String? = null

    @Volatile
    private var activeReloadAttemptId: Long? = null

    @Volatile
    private var lastReportedSkipToken: String? = null

    private val notificationLock = Any()
    private var pendingSameBucketSkipToken: String? = null
    private var deferredSkipJob: Job? = null

    private val attemptCounter = AtomicLong(System.nanoTime())

        private val _currentTransport = MutableStateFlow(currentTransportOf(connectivityManager))

        /**
         * Reactive view of the device's current transport class. Emits on every transition
         * the observer treats as meaningful (i.e. once per call to `applyTransport()` that
         * actually changed `lastTransport`). Seeded at construction from the live
         * `ConnectivityManager` state (not a placeholder `NONE`), so a collector that
         * subscribes before `start()` still reads the real transport on its first emission —
         * this is what lets the UI collect it directly without a separate snapshot seed or a
         * `drop(1)` race. `NONE` here always means "no active default network", never "unknown".
         */
        val currentTransport: StateFlow<CurrentTransport> = _currentTransport.asStateFlow()

        /**
         * Start observing transport changes. Caller supplies the `CoroutineScope` to launch
         * reload work in (typically `Application`-scoped so it outlives ViewModel rebuilds).
         */
        fun start(scope: CoroutineScope) {
            if (callback != null) {
                Log.d(TAG, "Already observing — skipping duplicate start()")
                return
            }
            val cb =
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        currentDefaultNetwork = network
                    }

                    override fun onCapabilitiesChanged(
                        network: Network,
                        networkCapabilities: NetworkCapabilities,
                    ) {
                        if (network == currentDefaultNetwork) {
                            applyTransport(
                                currentTransportOf(networkCapabilities),
                                scope,
                                networkToken(network),
                            )
                        }
                    }

                    override fun onLost(network: Network) {
                        if (network == currentDefaultNetwork) {
                            currentDefaultNetwork = null
                            applyTransport(
                                CurrentTransport.NONE,
                                scope,
                                lossNetworkToken(network),
                            )
                        }
                    }
                }
            // Refresh the construction-time seed before registration. Registration may
            // synchronously or asynchronously dispatch a newer default-network callback;
            // no snapshot write may occur after that callback or it could overwrite the
            // coherent callback result with stale transport A while `lastTransport` is B.
            _currentTransport.value = currentTransportOf(connectivityManager)
            try {
                connectivityManager.registerDefaultNetworkCallback(cb)
                callback = cb
                Log.d(TAG, "Transport observer started")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to register transport observer", e)
            }
        }

        /**
         * Stop observing. Idempotent.
         */
        fun stop() {
            callback?.let {
                try {
                    connectivityManager.unregisterNetworkCallback(it)
                } catch (e: Exception) {
                    Log.w(TAG, "Error unregistering transport observer", e)
                }
            }
            callback = null
            currentDefaultNetwork = null
            lastTransport = null
            reloadJob?.cancel()
            reloadJob = null
            activeReloadToken = null
            activeReloadAttemptId = null
            lastReportedSkipToken = null
            synchronized(notificationLock) {
                pendingSameBucketSkipToken = null
                deferredSkipJob?.cancel()
                deferredSkipJob = null
            }
            // Deliberately do NOT reset `_currentTransport` to NONE here — `stop()` runs
            // at app teardown, and a NONE blip on the StateFlow would lie to any UI still
            // alive (e.g. a Compose recomposition flushing during shutdown).
        }

        /**
         * Read the device's current transport without registering a callback. Used by
         * one-shot config-build sites (`StartupConfigLoader`, `applyInterfaceChanges`,
         * `syncNativeInterfaces`) where a synchronous read is wanted instead of collecting
         * the [currentTransport] Flow.
         */
        fun snapshotTransport(): CurrentTransport = currentTransportOf(connectivityManager)

        private fun applyTransport(
            transport: CurrentTransport,
            scope: CoroutineScope,
            networkToken: String,
        ) {
            if (transport == lastTransport) {
                // The service may still be waiting for this token if its own
                // callback order differed (for example, after a service-process
                // restart) or this is a same-bucket switch that needs no reload.
                // Do not skip while a reload is pending or active: that would
                // release the service wait before the reload lands, and an
                // ordinary skip for a newer token must follow the pending reload
                // so the service sees pending work first.
                val activeReload = reloadJob
                synchronized(notificationLock) {
                    if (activeReload?.isActive == true && activeReloadToken == networkToken) {
                        pendingSameBucketSkipToken = null
                        deferredSkipJob?.cancel()
                        deferredSkipJob = null
                    } else if (activeReload?.isActive == true) {
                        pendingSameBucketSkipToken = networkToken
                        if (deferredSkipJob?.isActive != true) {
                            deferredSkipJob =
                                scope.launch(Dispatchers.IO) {
                                    activeReload.join()
                                    synchronized(notificationLock) {
                                        val tokenToSkip =
                                            pendingSameBucketSkipToken?.takeIf {
                                                reloadJob === activeReload &&
                                                    lastTransport == transport
                                            }
                                        pendingSameBucketSkipToken = null
                                        deferredSkipJob = null
                                        if (tokenToSkip != null) {
                                            reportSkippedOnce(scope, tokenToSkip)
                                        }
                                    }
                                }
                        }
                    } else {
                        pendingSameBucketSkipToken = null
                        deferredSkipJob?.cancel()
                        deferredSkipJob = null
                        reportSkippedOnce(scope, networkToken)
                    }
                }
                return
            }
            val previous = lastTransport
            lastTransport = transport
            _currentTransport.value = transport
            synchronized(notificationLock) {
                pendingSameBucketSkipToken = null
                deferredSkipJob?.cancel()
                deferredSkipJob = null
            }
            Log.i(TAG, "Transport changed: $previous → $transport — re-filtering interfaces")
            // Cancel any in-flight reload — the latest transport wins. Report the
            // canceled token with its own old attempt id so the service invalidates
            // only that attempt, even if the cancellation reaches AIDL late or the
            // canceled job never reached the AIDL reload call.
            val previousToken = activeReloadToken
            val previousAttemptId = activeReloadAttemptId
            reloadJob?.cancel()
            if (previousToken != null && previousAttemptId != null) {
                launchSkipNotification(scope, previousToken, previousAttemptId, canceled = true)
            }
            val attemptId = nextAttemptId()
            activeReloadToken = networkToken
            activeReloadAttemptId = attemptId
            lastReportedSkipToken = null
            reloadJob =
                scope.launch(Dispatchers.IO) {
                    try {
                        transportAdmin.notifyInterfaceReloadPending(attemptId)
                        val configs = interfaceRepository.enabledInterfaces.first()
                        val filtered = filterByTransport(configs, transport)
                        Log.d(
                            TAG,
                            "Reload-on-transport: ${configs.size} enabled → ${filtered.size} active for $transport",
                        )
                        transportAdmin.reloadInterfacesForNetwork(filtered, networkToken, attemptId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to reload interfaces on transport change", e)
                        // Release the service announce wait for this network token:
                        // no observer reload will land, so the announce must still
                        // proceed instead of hanging forever.
                        notifySkipped(networkToken, attemptId, canceled = false, error = true)
                    }
                }
        }

        private fun nextAttemptId(): Long = attemptCounter.incrementAndGet()

        private fun reportSkippedOnce(
            scope: CoroutineScope,
            networkToken: String,
        ) {
            if (lastReportedSkipToken == networkToken) return
            lastReportedSkipToken = networkToken
            launchSkipNotification(scope, networkToken, nextAttemptId(), canceled = false)
        }

        private fun launchSkipNotification(
            scope: CoroutineScope,
            networkToken: String,
            attemptId: Long,
            canceled: Boolean,
            error: Boolean = false,
        ) {
            scope.launch(Dispatchers.IO) {
                notifySkipped(networkToken, attemptId, canceled, error)
            }
        }

        private suspend fun notifySkipped(
            networkToken: String,
            attemptId: Long,
            canceled: Boolean,
            error: Boolean = false,
        ) {
            try {
                transportAdmin.notifyInterfaceReloadSkipped(
                    networkToken,
                    attemptId,
                    canceled,
                    error,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to report skipped interface reload", e)
            }
        }
    }
