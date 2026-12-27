package network.columba.app.rns.host.binder

import android.os.Binder
import android.util.Log

/**
 * Local shutdown handle for ReticulumService.
 *
 * The service process owns foreground lifecycle, wake locks, BLE coordination,
 * and network monitoring; it no longer brokers protocol calls. Network-change
 * announces go directly through the local RnsBackend, so this binder exposes
 * only ACTION_STOP's [shutdown] hook.
 */
class ReticulumServiceBinder(
    private val onShutdown: () -> Unit,
) : Binder() {
    companion object {
        private const val TAG = "ReticulumServiceBinder"
    }

    fun shutdown() {
        Log.d(TAG, "Shutdown called")
        onShutdown()
    }
}
