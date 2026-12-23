package network.columba.app.rns.host

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import network.columba.app.rns.api.BackendCapabilities

/**
 * Polls RNode battery only while the provider reports battery support and a
 * live/online RNode is available. The availability StateFlow is the provider's
 * one source of truth for hot-plug, reconnect and removal, so deciding whether
 * to poll never costs an extra [getRNodeBattery] read.
 *
 * A relevant false transition clears the notification battery once (-1). While
 * relevant, a -1 reading (unknown firmware value) keeps the 15 s cadence so a
 * later frame can surface without treating absence as absent hardware.
 */
internal class RNodeBatteryPoller(
    private val capabilities: StateFlow<BackendCapabilities>,
    private val rnodeAvailable: StateFlow<Boolean>,
    private val readBattery: suspend () -> Int,
    private val publishBattery: (Int) -> Unit,
    private val intervalMs: Long = DEFAULT_INTERVAL_MS,
) {
    companion object {
        const val DEFAULT_INTERVAL_MS = 15_000L
        private const val TAG = "RNodeBatteryPoller"
    }

    fun start(scope: CoroutineScope): Job =
        scope.launch {
            var wasRelevant = false
            combine(capabilities, rnodeAvailable) { caps, available ->
                caps.interfaces.rnodeBatteryReporting != BackendCapabilities.Support.UNSUPPORTED && available
            }
                .distinctUntilChanged()
                .collectLatest { relevant ->
                    if (!relevant) {
                        if (wasRelevant) {
                            wasRelevant = false
                            publishBattery(-1)
                        }
                        return@collectLatest
                    }
                    wasRelevant = true
                    while (isActive) {
                        val battery =
                            try {
                                readBattery()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w(TAG, "RNode battery read failed", e)
                                -1
                            }
                        publishBattery(battery)
                        delay(intervalMs.coerceAtLeast(1L))
                    }
                }
        }
}
