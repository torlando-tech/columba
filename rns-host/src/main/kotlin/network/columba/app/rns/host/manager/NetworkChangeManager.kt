package network.columba.app.rns.host.manager

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log

/**
 * Monitors network connectivity changes and triggers lock reacquisition.
 *
 * When network connectivity changes (WiFi reconnects, mobile data switches, etc.),
 * Android may release or invalidate the wake locks and multicast locks that the
 * service depends on. This manager detects those changes and ensures locks are
 * reacquired.
 *
 * Additionally, triggers an LXMF announce on network changes so that peers can
 * discover this device on the new network.
 *
 * Inspired by Sideband's carrier change detection pattern.
 *
 * Per-interface network restrictions (Wi-Fi only / cellular only) are enforced by
 * a separate observer in the main process (see `InterfaceTransportObserver`); this
 * manager runs in the `:reticulum` service process. Both observers monitor the same
 * `ConnectivityManager` independently, so each process sees its own callback
 * delivery order. Announce decisions wait for the default network capabilities
 * callback so the service knows whether the transport class changed and passes
 * the network token needed to correlate with the observer's reload.
 */
class NetworkChangeManager(
    private val context: Context,
    private val lockManager: LockManager,
    private val onNetworkChanged: (networkToken: String, requiresInterfaceReload: Boolean) -> Unit =
        { _, _ -> },
    private val onTransportChanged: (CurrentTransport) -> Unit = {},
    private val onNetworkLost: (networkToken: String) -> Unit = {},
) {
    companion object {
        private const val TAG = "NetworkChangeManager"
    }

    private val connectivityManager: ConnectivityManager by lazy {
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    }

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var isMonitoring = false
    private var currentDefaultNetwork: Network? = null
    private var pendingNetworkChangeToken: String? = null

    // Last-emitted transport, used to suppress duplicate `onTransportChanged` callbacks
    // when capabilities update without actually changing the transport class. Initialised
    // to null so the first observed transport always fires (including NONE-on-startup).
    private var lastTransport: CurrentTransport? = null

    /**
     * Start monitoring network changes.
     * Safe to call multiple times - previous callback will be unregistered first.
     */
    fun start() {
        if (isMonitoring) {
            stop()
        }

        networkCallback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val previous = currentDefaultNetwork
                    currentDefaultNetwork = network
                    Log.d(TAG, "Default network available: $network (previous: $previous)")

                    // Trigger on first connection OR default-network switch. The
                    // caller guards against premature invocation before Reticulum
                    // is initialized; announce waits for the capabilities callback
                    // that follows onAvailable so transport classification is live.
                    if (previous == null || previous != network) {
                        Log.i(TAG, "Network changed - reacquiring locks")
                        pendingNetworkChangeToken = networkToken(network)
                        reacquireLocksOnNetworkChange()
                    }
                }

                override fun onLost(network: Network) {
                    Log.d(TAG, "Network lost: $network")
                    // Only the current default route can drive transport loss. If another
                    // callback already promoted a replacement default, ignore this stale loss.
                    if (currentDefaultNetwork == network) {
                        currentDefaultNetwork = null
                        pendingNetworkChangeToken = null
                        notifyNetworkLost(networkToken(network))
                        emitTransportIfChanged(CurrentTransport.NONE)
                    }
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities,
                ) {
                    // Log capability changes for debugging
                    val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    val isValidated = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    Log.v(TAG, "Network capabilities changed: internet=$hasInternet, validated=$isValidated")

                    // Only the current default route can drive transport classification.
                    if (network == currentDefaultNetwork) {
                        val transportChanged =
                            emitTransportIfChanged(currentTransportOf(networkCapabilities))
                        val pendingToken = pendingNetworkChangeToken
                        if (pendingToken != null) {
                            pendingNetworkChangeToken = null
                            notifyNetworkChanged(pendingToken, transportChanged)
                        }
                    }
                }
            }

        try {
            connectivityManager.registerDefaultNetworkCallback(networkCallback!!)
            isMonitoring = true
            Log.d(TAG, "Network monitoring started")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register network callback", e)
        }
    }

    /**
     * Stop monitoring network changes.
     * Safe to call multiple times or when not monitoring.
     */
    fun stop() {
        networkCallback?.let { callback ->
            try {
                connectivityManager.unregisterNetworkCallback(callback)
                Log.d(TAG, "Network monitoring stopped")
            } catch (e: Exception) {
                Log.w(TAG, "Error unregistering network callback", e)
            }
        }
        networkCallback = null
        isMonitoring = false
        currentDefaultNetwork = null
        pendingNetworkChangeToken = null
        lastTransport = null
    }

    /**
     * Check if network monitoring is active.
     */
    fun isMonitoring(): Boolean = isMonitoring

    /**
     * Reacquire all locks to ensure they're valid on the new network.
     */
    private fun reacquireLocksOnNetworkChange() {
        try {
            lockManager.acquireAll()
            Log.d(TAG, "Locks reacquired after network change")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to reacquire locks after network change", e)
        }
    }

    /**
     * Notify the announce handler once the new default network's capabilities
     * classify its transport, so the handler knows whether the main-process
     * observer will reload interfaces filtered for the new transport class.
     */
    private fun notifyNetworkChanged(
        networkToken: String,
        transportChanged: Boolean,
    ) {
        try {
            onNetworkChanged(networkToken, transportChanged)
        } catch (e: Exception) {
            Log.e(TAG, "Error in network change callback", e)
        }
    }

    private fun notifyNetworkLost(networkToken: String) {
        try {
            onNetworkLost(networkToken)
        } catch (e: Exception) {
            Log.e(TAG, "Error in network lost callback", e)
        }
    }

    private fun emitTransportIfChanged(transport: CurrentTransport): Boolean {
        if (transport == lastTransport) return false
        lastTransport = transport
        try {
            onTransportChanged(transport)
        } catch (e: Exception) {
            Log.e(TAG, "Error in transport change callback", e)
        }
        return true
    }
}
